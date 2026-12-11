package com.diary.bot;

import com.diary.bot.command.BotCommand;
import com.diary.domain.DiaryEntry;
import com.diary.service.EntryService;
import com.diary.service.FolderService;
import java.util.function.IntConsumer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Маршрутизує дії зі списками, картками й чернетками у приватному чаті.
 * Передає їх відповідно до {@link EntryListScreen}, {@link EntryCardScreen}
 * і {@link DraftFlow}, а сам зберігає прив’язки до повідомлень і переходи між сценаріями.
 * {@code /entries} показує найновіші записи, з яких можна перейти до фільтрів
 * і сторінок або відкрити картку з діями редагування та видалення.
 *
 * <p>Стан списків і чернеток зберігається в пам’яті. Кнопки відкритої картки
 * можуть працювати після перезапуску, оскільки містять ідентифікатор запису.
 * Доступ до самого запису перевіряється за ідентифікатором власника.
 */
public final class EntryMenu implements BotCommand, FolderMenu.EntryActions {

    public static final String NAME = "/entries";
    public static final String BUTTON_TEXT = "Записи";
    public static final String RECENT_BUTTON = "🕘 Останні";

    /**
     * Розпізнає обидва текстові підписи кнопки списку.
     *
     * @param text отриманий текст, який потрібно зіставити з кнопкою списку
     * @return {@code true} для «Останні» та старого підпису «Записи»
     */
    static boolean isEntriesButton(String text) {
        return RECENT_BUTTON.equals(text) || BUTTON_TEXT.equals(text);
    }

    private static final Logger LOG = Logger.getLogger(EntryMenu.class.getName());

    private final Map<Long, Integer> lastEntriesButtonMessages = new HashMap<>();
    private final ChatUi ui;
    private final FolderMenu folders;
    private final EntryService service;
    private final MessageGateway gateway;
    private final ScreenRenderer renderer;
    static final MessageGateway.Button HIDE = new MessageGateway.Button("Прибрати", CallbackData.HIDE);
    /**
     * Ключ повідомлення в чаті. Одного ID повідомлення недостатньо, бо він належить конкретному чату.
     *
     * @param chat ідентифікатор чату
     * @param id ідентифікатор повідомлення всередині чату
     */
    private record ListMessage(long chat, int id) {}
    private final CardContinuations continuations;

    private final Map<ListMessage, Session> deletePrompts = new HashMap<>();
    private final Map<ListMessage, Session> lists = new HashMap<>();
    private final Map<Long, Session> sessions = new HashMap<>(); // список або створення
    private final Map<Long, Session> editors = new HashMap<>();  // активні кнопки однієї картки

    /**
     * Створює меню з окремим контролером нижньої клавіатури.
     *
     * @param service сервіс операцій із записами
     * @param gateway шлюз для надсилання й редагування повідомлень
     */
    public EntryMenu(EntryService service, MessageGateway gateway) {
        this(service, gateway, new ChatUi(gateway));
    }

    /**
     * Створює меню зі спільним для команд контролером клавіатури.
     *
     * @param service сервіс операцій із записами
     * @param gateway шлюз для надсилання й редагування повідомлень
     * @param ui контролер нижньої клавіатури й тимчасових повідомлень
     */
    public EntryMenu(EntryService service, MessageGateway gateway, ChatUi ui) {
        this(service, gateway, ui, null);
    }

    /**
     * Створює меню із сервісом папок; без нього навігація папками недоступна.
     *
     * @param service сервіс операцій із записами
     * @param gateway шлюз для надсилання й редагування повідомлень
     * @param ui контролер нижньої клавіатури й тимчасових повідомлень
     * @param folderService сервіс папок або {@code null}, якщо вони вимкнені
     */
    public EntryMenu(EntryService service, MessageGateway gateway, ChatUi ui, FolderService folderService) {
        this.folders = folderService == null ? null : new FolderMenu(folderService, this, gateway, ui);
        this.ui = ui;
        this.service = service;
        this.gateway = gateway;
        this.renderer = new ScreenRenderer(gateway, ui);
        this.continuations = new CardContinuations(renderer);
    }

    /**
     * Повертає меню папок, якщо його підключено під час запуску.
     *
     * @return підключене меню папок
     * @throws NullPointerException якщо сервіс папок не підключено
     */
    public FolderMenu folders() { return java.util.Objects.requireNonNull(folders); }

    /**
     * Формує підпис розташування запису в дереві папок.
     *
     * @param user ідентифікатор власника даних
     * @param folder ідентифікатор папки або {@code null} для запису без папки
     * @return підпис папки або позначення розділу «Без папки»
     */
    private String location(long user, Long folder) {
        return folder == null ? FolderMenu.UNFILED : folders().location(user, folder);
    }

    /**
     * Закриває лише списки, відкриті з меню папок цього чату.
     *
     * @param user ідентифікатор власника даних
     * @param chat ідентифікатор чату Telegram
     */
    @Override public void closeFolderLists(long user, long chat) {
        // «Усі записи» передає повідомлення з FolderMenu до списку періодів.
        for (Session list : List.copyOf(lists.values())) {
            if (list.user == user && list.chat == chat && list.returnToFolders != null) list.hide();
        }
        Session current = sessions.get(user);
        if (current != null && current.chat == chat && current.returnToFolders != null) current.hide();
    }

    /**
     * Відкриває окрему картку після читання запису власника.
     *
     * @param user ідентифікатор власника даних
     * @param chat ідентифікатор чату Telegram
     * @param id ідентифікатор запису
     * @throws IllegalArgumentException якщо запис не знайдено для цього власника
     */
    @Override public void showCard(long user, long chat, long id) {
        DiaryEntry entry = service.findById(id, user)
                .orElseThrow(() -> new IllegalArgumentException("Запис уже недоступний."));
        new Session(user, chat).cardScreen.detail(entry, 0, "");
    }

    /**
     * Замінює меню папок списком і зберігає спосіб повернення.
     *
     * @param user ідентифікатор власника даних
     * @param chat ідентифікатор чату Telegram
     * @param source ідентифікатор повідомлення, яке ініціювало дію
     * @param returnToFolders перехід назад у меню папок, який отримує ID поточного повідомлення
     */
    @Override public void showAll(long user, long chat, int source, IntConsumer returnToFolders) {
        Session browser = sessionFor(new IncomingMessage(user, chat, NAME));
        browser.messageId = source;
        browser.returnToFolders = returnToFolders;
        browser.listScreen.list(0, 0);
    }

    /**
     * Починає створення запису в обраній папці або без папки.
     *
     * @param user ідентифікатор власника даних
     * @param chat ідентифікатор чату Telegram
     * @param folder ідентифікатор папки або {@code null} для запису без папки
     */
    @Override public void startInFolder(long user, long chat, Long folder) {
        startCreation(new IncomingMessage(user, chat, "/new"), null, null, folder);
    }

    /** {@inheritDoc} */
    @Override
    public String name() {
        return NAME;
    }

    /**
     * Показує першу сторінку за весь час та залишає доступ до фільтрів.
     *
     * @param message вхідне повідомлення з даними відправника й чату
     */
    @Override
    public void execute(IncomingMessage message) {
        ui.ensureHome(message.chatId());
        if (RECENT_BUTTON.equals(message.text())) {
            for (Session list : List.copyOf(lists.values())) {
                if (list.user == message.userId() && list.chat == message.chatId()) list.hide();
            }
        }
        Session browser = sessionFor(message);
        if (isEntriesButton(message.text())) browser.entriesRequestId = message.messageId();
        browser.listScreen.list(0, 0);
        browser.listScreen.markInitialList();
    }

    /**
     * Відновлює дії відкритої картки та виділяє нову сесію навігації або створення.
     *
     * @param message вхідне повідомлення з даними відправника й чату
     * @return нова сесія, яка зареєстрована для власника
     */
    private Session sessionFor(IncomingMessage message) {
        restoreIdleCard(message.userId());
        Session old = sessions.get(message.userId());
        if (old != null && !old.listScreen.showingEntries()) old.hide();
        Session next = new Session(message.userId(), message.chatId());
        sessions.put(message.userId(), next);
        return next;
    }

    /**
     * Відкриває чернетку: запитує назву або переходить до опису, якщо назву передано.
     *
     * @param message вхідне повідомлення з даними відправника й чату
     * @param title назва нового запису або {@code null}, щоб запитати її окремо
     * @param firstPart перша частина опису, якщо її передано разом із командою
     */
    public void startCreation(IncomingMessage message, String title, String firstPart) {
        startCreation(message, title, firstPart, null);
    }

    /**
     * Створює сесію введення для власника, визначає папку нового запису та відкриває запит назви або одразу
     * запит опису.
     *
     * @param message вхідне повідомлення з даними відправника й чату
     * @param title назва нового запису або {@code null}, щоб запитати її окремо
     * @param firstPart перша частина опису, якщо її передано разом із командою
     * @param folder ідентифікатор папки або {@code null} для запису без папки
     */
    private void startCreation(IncomingMessage message, String title, String firstPart, Long folder) {
        Session session = sessionFor(message);
        session.draft.destination(folder, location(session.user, folder));
        ui.clearHome(message.chatId());
        session.draft.remember(message);
        if (title == null) {
            session.draft.askTitle();
        } else {
            session.draft.startBody(title, firstPart);
        }
    }

    /**
     * Відкриває власний запис і готує чернетку заміни назви та опису.
     *
     * @param message вхідне повідомлення з даними відправника й чату
     * @param id ідентифікатор запису
     * @param title нова назва, яка зберігається під час підтвердження редагування
     * @param firstPart перша частина опису, якщо її передано разом із командою
     * @throws IllegalArgumentException якщо запис недоступний або нова назва невалідна
     */
    public void startUpdate(IncomingMessage message, long id, String title, String firstPart) {
        restoreIdleCard(message.userId());
        var entry = service.findById(id, message.userId()).orElseThrow(
                () -> new IllegalArgumentException("Запис недоступний."));
        Session card = new Session(message.userId(), message.chatId());
        card.cardScreen.detail(entry, 0, "");
        card.draft.remember(message);
        card.draft.replace(card.entryId, entry.getTitle(), title, firstPart);
    }

    /**
     * Підтверджує натискання Telegram і виконує дію поточного меню.
     *
     * @param user ідентифікатор відправника натискання
     * @param chat ідентифікатор чату повідомлення з меню
     * @param source ідентифікатор саме того повідомлення, під яким натиснули кнопку
     * @param visibleText текст картки, який користувач бачить перед редагуванням
     * @param callbackId ідентифікатор запиту Telegram для підтвердження
     * @param data дані кнопки: ключ поточного екрана або закодована дія картки
     */
    public void callback(long user, long chat, int source, String visibleText,
                         String callbackId, String data) {
        String hint = null;
        try {
            hint = press(new ButtonPress(user, chat, source, visibleText, data));
        } catch (IllegalArgumentException e) {
            hint = e.getMessage();
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Entry menu action failed", e);
            hint = CommandRouter.GENERIC_ERROR_MESSAGE;
        } finally {
            try {
                gateway.answerCallback(callbackId, hint);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Callback acknowledgement failed", e);
            }
        }
    }

    /**
     * Дані одного натискання; {@code source} — ID повідомлення з кнопкою.
     *
     * @param user ідентифікатор відправника
     * @param chat ідентифікатор чату
     * @param source ідентифікатор повідомлення з кнопкою
     * @param visibleText текст повідомлення-джерела, якщо він доступний
     * @param data протокольний рядок або тимчасовий ключ кнопки
     */
    private record ButtonPress(long user, long chat, int source, String visibleText, String data) {}

    /**
     * Вибирає обробник у порядку пріоритетів. Підтвердження та продовження
     * мають пріоритет над звичайними кнопками; захист чернетки — над навігацією.
     * <p>
     * Спершу перевіряє чинне підтвердження видалення й останню частину довгого тексту. Потім враховує активне
     * введення, розрізняє кнопки папки та картки й лише наприкінці шукає локальну дію екрана. Такий порядок
     * запобігає виконанню навігації поверх незбереженої чернетки.
     *
     * @return підказка для Telegram або {@code null}, якщо підказка не потрібна
     * @param button дані натискання разом із чатом, відправником та джерелом
     */
    private String press(ButtonPress button) {
        String data = button.data();
        if (data == null) return null;

        long user = button.user();
        long chat = button.chat();
        int source = button.source();
        var key = new ListMessage(chat, source);
        Session prompt = deletePrompts.get(key);
        if (prompt != null) return confirmCardDeletion(button, key, prompt);
        if (CallbackData.COLLAPSE.equals(data)) return collapseContinuation(button);

        Session browser = sessions.get(user);
        Session editor = editors.get(user);
        Session list = lists.get(key);
        if (list != null && list.user != user) return null;

        Session input = activeInput(user);
        if (input != null && input.draft.ownsConfirmation(source) && input.chat == chat) {
            input.draft.decideExit(CallbackData.DISCARD.equals(data));
            return null;
        }
        if (CallbackData.SNAPSHOT_ACTIONS.equals(data)) {
            renderer.buttons(chat, source, List.of(HIDE));
            return null;
        }
        if (CallbackData.isDraft(data)) {
            pressDraft(button, input);
            return null;
        }
        if (HIDE.data().equals(data)) {
            hideFromButton(button, input, list, browser, editor);
            return null;
        }

        if (input != null && !matches(input, chat, source)) {
            if (CallbackData.requestsCardInputExit(data)) {
                input.draft.confirmExit(() -> press(button));
            }
            return "Спочатку заверши або скасуй поточне введення.";
        }
        if (folders != null && CallbackData.isFolder(data)) return folders.press(user, chat, source, data);
        if (folders != null && folders.isNaming(user)) return "Заверши введення назви або натисни «Скасувати».";
        if (CallbackData.isCard(data)) return pressCard(button, editor);
        return pressScreen(button, list, browser, editor);
    }

    /**
     * Приймає лише дію власника з чинного екрана підтвердження видалення картки.
     * <p>
     * Обробник виконується тільки для власника і чинної дії. Після успішного виконання дія більше не
     * приймається з цієї прив’язки; під час активного введення підтвердження не споживається.
     *
     * @param button дані натискання разом із чатом, відправником та джерелом
     * @param source ключ повідомлення підтвердження в конкретному чаті
     * @param prompt сесія, що зареєструвала чинне підтвердження видалення
     * @return підказка, якщо активне введення блокує дію, інакше {@code null}
     */
    private String confirmCardDeletion(ButtonPress button, ListMessage source, Session prompt) {
        Runnable choice = prompt.actions.get(button.data());
        if (prompt.user != button.user() || choice == null) return null;
        if (activeInput(button.user()) != null) return "Спочатку заверши або скасуй поточне введення.";
        choice.run();
        deletePrompts.remove(source);
        return null;
    }

    /**
     * Повертає картку на її сторінку через останнє продовження власника.
     *
     * @param button дані натискання разом із чатом, відправником та джерелом
     * @return підказка, якщо продовження застаріло або недоступне, інакше результат дії картки
     */
    private String collapseContinuation(ButtonPress button) {
        var reading = continuations.position(button.chat(), button.source());
        if (reading == null || reading.owner() != button.user()) {
            return "Цю розгорнуту картку вже закрито.";
        }
        var view = new CallbackData.Card(reading.entry(), reading.offset(), CallbackAction.VIEW);
        return press(new ButtonPress(button.user(), button.chat(), reading.card(), "", view.format()));
    }

    /**
     * Зберігає або скасовує чернетку лише з повідомлення її поточної підказки.
     *
     * @param button дані натискання разом із чатом, відправником та джерелом
     * @param input активний сценарій введення або {@code null}, якщо його немає
     */
    private void pressDraft(ButtonPress button, Session input) {
        if (input == null || input.chat != button.chat() || !input.draft.ownsPrompt(button.source())) return;
        if (CallbackData.DRAFT_SAVE.equals(button.data())) {
            input.draft.saveFromPrompt();
        }
        if (CallbackData.DRAFT_CANCEL.equals(button.data())) input.draft.requestCancel();
    }

    /**
     * Прибирає повідомлення та його продовження, не видаляючи дані щоденника.
     *
     * @param button дані натискання разом із чатом, відправником та джерелом
     * @param input активний сценарій введення або {@code null}, якщо його немає
     * @param list список, прив’язаний до повідомлення-джерела, або {@code null}
     * @param browser поточна сесія навігації користувача або {@code null}
     * @param editor поточна сесія редагування картки або {@code null}
     */
    private void hideFromButton(ButtonPress button, Session input, Session list, Session browser, Session editor) {
        long user = button.user();
        long chat = button.chat();
        int source = button.source();
        continuations.remove(chat, source);
        if (folders != null) folders.cardHidden(user, source);
        if (matches(input, chat, source)) {
            input.draft.requestCancel();
        } else if (list != null) {
            list.hide();
        } else {
            renderer.hide(chat, source);
            if (matches(browser, chat, source)) sessions.remove(user);
            if (matches(editor, chat, source)) editors.remove(user);
        }
    }

    /**
     * Відновлює контекст картки з кнопки після перевірки власника запису.
     * <p>
     * Дані кнопки дозволяють відкрити звичайну картку навіть після перезапуску. Ідентифікатор із кнопки не є
     * доказом доступу: сервіс перечитує запис разом із перевіреним власником.
     *
     * @param button дані натискання разом із чатом, відправником та джерелом
     * @param editor поточна сесія редагування картки або {@code null}
     * @return підказка про доступність або результат дії, що може бути {@code null}
     */
    private String pressCard(ButtonPress button, Session editor) {
        if (matches(editor, button.chat(), button.source())) return null;
        var payload = CallbackData.parseCard(button.data());
        if (payload == null) return null;
        var result = service.findById(payload.id(), button.user());
        if (result.isEmpty()) return "Запис уже недоступний.";

        DiaryEntry entry = result.get();
        Session card = new Session(button.user(), button.chat());
        card.messageId = button.source();
        card.entryId = payload.id();
        card.offset = CardText.start(entry.getContent(), payload.offset());
        card.cardEntry = entry;
        card.lastText = button.visibleText();
        if (editor != null && !matches(editor, button.chat(), button.source())) editor.open(editor.entryId);
        return runCardAction(card, entry, payload, button.source());
    }

    /**
     * Виконує дію картки; повний перегляд перед редагуванням або перенесенням згортається.
     *
     * @param card сесія перевіреної картки з поточним повідомленням і позицією
     * @param entry запис, прочитаний для власника, який натиснув кнопку
     * @param payload розібрані дані кнопки картки: запис, позиція та дія
     * @param source ідентифікатор повідомлення, яке ініціювало дію
     * @return підказка на першій або останній сторінці, інакше {@code null}
     */
    private String runCardAction(Session card, DiaryEntry entry, CallbackData.Card payload, int source) {
        CallbackAction action = payload.action();
        if (action == CallbackAction.FULL_EDIT || action == CallbackAction.FULL_MOVE) {
            card.cardScreen.detail(entry, card.offset, "");
            action = action == CallbackAction.FULL_EDIT ? CallbackAction.EDIT : CallbackAction.MOVE;
        }
        switch (action) {
            case EDGE_FIRST -> { return "Це перша сторінка."; }
            case EDGE_LAST -> { return "Це остання сторінка."; }
            case FOLDER -> folders().openContaining(card.user, card.chat, entry.getFolderId());
            case EXPAND -> card.cardScreen.expand();
            case EXPANDED_ACTIONS -> card.cardScreen.actionButtons(true);
            case EXPANDED_CLOSE -> renderer.buttons(card.chat, source, card.cardScreen.fullButtons());
            case MOVE -> {
                card.cardScreen.detail(entry, card.offset, "");
                folders().pick(card.user, card.chat, payload.id(), card.messageId, () -> card.open(payload.id()));
            }
            case VIEW -> card.cardScreen.detail(entry, payload.offset(), "");
            case ACTIONS -> card.cardScreen.actionMenu();
            case EDIT -> card.edit();
            case DELETE, FULL_DELETE -> card.cardScreen.confirmDelete(action == CallbackAction.FULL_DELETE);
            case LIST -> card.backToList("");
            default -> { }
        }
        return null;
    }

    /**
     * Виконує тимчасову дію лише для екрана, який зареєстрував її ключ.
     *
     * @param button дані натискання разом із чатом, відправником та джерелом
     * @param list список, прив’язаний до повідомлення-джерела, або {@code null}
     * @param browser поточна сесія навігації користувача або {@code null}
     * @param editor поточна сесія редагування картки або {@code null}
     * @return одноразова підказка, якщо дія її встановила, інакше {@code null}
     */
    private String pressScreen(ButtonPress button, Session list, Session browser, Session editor) {
        Session target = matches(editor, button.chat(), button.source()) ? editor : browser;
        if (list != null) target = list;
        if (!matches(target, button.chat(), button.source())) return null;
        var action = target.actions.get(button.data());
        if (action == null) return null;
        if (target == browser && !target.draft.active()) restoreIdleCard(button.user());
        action.run();
        String hint = target.tapHint;
        target.tapHint = null;
        return hint;
    }

    /**
     * Повертає звичайні кнопки картки, якщо редагування тексту ще не почалося.
     *
     * @param user ідентифікатор власника даних
     */
    private void restoreIdleCard(long user) {
        Session editor = editors.get(user);
        if (editor != null && !editor.draft.active()) editor.open(editor.entryId);
    }

    /**
     * Перевіряє, чи відповідає повідомлення екрану сесії в тому самому чаті.
     *
     * @param session сесія для зіставлення або {@code null}
     * @param chat ідентифікатор чату Telegram
     * @param message ідентифікатор повідомлення, яке треба зіставити із сесією
     * @return {@code true}, якщо сесія прив’язана саме до цього чату й повідомлення
     */
    private boolean matches(Session session, long chat, int message) {
        return session != null && session.chat == chat && session.messageId != null
                && session.messageId == message;
    }

    /**
     * Приймає назву або дослівну частину опису. Введення опису завершує кнопка.
     * <p>
     * Повідомлення для введення назви папки має пріоритет. Інакше текст приймається лише активною чернеткою
     * того самого чату; нерозпізнане повідомлення може далі обробити маршрутизатор команд.
     *
     * @param message текстове повідомлення з приватного чату
     * @return {@code true}, якщо активне введення обробило текст або команду збереження чи скасування
     */
    public boolean handleText(IncomingMessage message) {
        if (folders != null && folders.isNaming(message.userId())) {
            try {
                return folders.acceptName(message);
            } catch (IllegalArgumentException e) {
                folders.nameError(message.userId(), e.getMessage());
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Folder input failed", e);
                folders.nameError(message.userId(), CommandRouter.GENERIC_ERROR_MESSAGE);
            }
            return true;
        }
        Session session = activeInput(message.userId());
        if (session == null || session.chat != message.chatId()) return false;
        session.draft.handleText(message);
        return true;
    }

    /**
     * Виконує перехід або запитує підтвердження, якщо є незбережене введення.
     *
     * @param message вхідне повідомлення з даними відправника й чату
     * @param action дія, що виконується після відповідного натискання
     */
    void navigate(IncomingMessage message, Runnable action) {
        if (isEntriesButton(message.text()) && message.messageId() != null) {
            Integer previous = lastEntriesButtonMessages.put(message.chatId(), message.messageId());
            if (!message.messageId().equals(previous)) renderer.cleanup(message.chatId(), previous);
        }
        if (folders != null) folders.leaveInput(message.userId());
        Session active = activeInput(message.userId());
        if (active != null) active.draft.confirmExit(action);
        else {
            Session browser = sessions.get(message.userId());
            if (browser != null && browser.listScreen.replaceOnNavigation()) browser.hide();
            restoreIdleCard(message.userId());
            action.run();
        }
    }

    /**
     * Повертає сесію, що зараз приймає текст, надаючи перевагу редагуванню.
     *
     * @param user ідентифікатор власника даних
     * @return активний редактор або чернетка створення; {@code null}, якщо введення немає
     */
    private Session activeInput(long user) {
        Session current = editors.get(user);
        if (current == null || !current.draft.active()) current = sessions.get(user);
        return current != null && current.draft.active() ? current : null;
    }

    /** Стан одного списку, картки або операції введення для власника і чату. */
    final class Session implements EntryListScreen.View, DraftFlow.View {
        final DraftFlow draft;
        IntConsumer returnToFolders;
        final long user;
        final long chat;

        Map<String, Runnable> actions = Map.of();
        Integer entriesRequestId;
        final EntryListScreen listScreen;
        final EntryCardScreen cardScreen;
        Integer messageId;
        String lastText;
        List<MessageGateway.Button> lastButtons = List.of();
        long entryId;
        int offset;
        DiaryEntry cardEntry;
        String tapHint;
        /**
         * Прив’язує сесію до власника й приватного чату.
         *
         * @param user ідентифікатор власника даних
         * @param chat ідентифікатор чату Telegram
         */
        Session(long user, long chat) {
            this.user = user;
            this.chat = chat;
            this.cardScreen = new EntryCardScreen(this, renderer, folders != null);
            this.listScreen = new EntryListScreen(user, service, this);
            this.draft = new DraftFlow(user, chat, service, ui, renderer, this);
        }

        /**
         * Показує текст екрана та зареєстровані для нього дії.
         *
         * @param text текст, з яким працює операція
         * @param choices підписи й дії кнопок поточного екрана
         */
        void show(String text, MenuChoice... choices) {
            render(text, false, choices);
        }

        /**
         * Оновлює лише кнопки картки й призначає її активним редактором.
         *
         * @param choices підписи й дії кнопок поточного екрана
         */
        void controls(MenuChoice... choices) {
            render(lastText, true, choices);
            editors.put(user, this);
        }

        /**
         * Готує ключі поточного екрана й завершує попередній стан введення.
         * <p>
         * Спочатку формує кнопки з тимчасовими ключами, потім надсилає їх або оновлює повідомлення. Лише після
         * успішного показу зберігає нові дії та скидає поточний крок введення.
         *
         * @param text текст екрана або вже показаний текст під час оновлення самих кнопок
         * @param buttonsOnly чи оновити тільки кнопки, не редагуючи текст
         * @param choices підписи й дії кнопок поточного екрана
         */
        void render(String text, boolean buttonsOnly, MenuChoice... choices) {
            Map<String, Runnable> next = new HashMap<>();
            List<MessageGateway.Button> buttons = new ArrayList<>();

            for (MenuChoice choice : choices) {
                String key = CallbackData.screenKey();
                next.put(key, choice.action());
                buttons.add(new MessageGateway.Button(choice.label(), key, choice.sameRow()));
            }

            if (returnToFolders != null) {
                String back = CallbackData.screenKey();
                next.put(back, () -> {
                    lists.remove(new ListMessage(chat, messageId));
                    sessions.remove(user, this);
                    returnToFolders.accept(messageId);
                });
                buttons.add(new MessageGateway.Button("⬅️ До папок", back));
                String close = CallbackData.screenKey();
                next.put(close, this::hide);
                buttons.add(new MessageGateway.Button("Закрити список", close));
            } else if (listScreen.showingEntries()) buttons.add(HIDE);
            else if (!buttonsOnly && entryId == 0) {
                String close = CallbackData.screenKey();
                next.put(close, this::hide);
                buttons.add(new MessageGateway.Button("Закрити меню", close));
            }
            if (buttonsOnly) renderer.buttons(chat, messageId, buttons);
            else display(text, buttons);
            actions = next;
            lastButtons = buttons;
            draft.resetInput();
        }

        /**
         * Надсилає новий екран або замінює вміст повідомлення екрана.
         *
         * @param text текст, з яким працює операція
         * @param buttons inline-кнопки в порядку показу
         */
        void display(String text, List<MessageGateway.Button> buttons) {
            messageId = renderer.menu(chat, messageId, text, buttons);
            lastText = text;
        }

        /**
         * Показує помилку на поточному кроці, не відкидаючи чернетку.
         *
         * @param text повідомлення для активної підказки або поточного екрана
         */
        @Override
        public void hint(String text) {
            if (draft.showHint(text)) return;
            if (text.equals(lastText)) return;
            try {
                String prompt = entryId == 0 || lastText == null ? text : lastText + "\n\n" + text;
                String original = lastText;
                display(prompt, lastButtons);
                if (entryId != 0) lastText = original;
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Could not update input hint", e);
            }
        }

        /** {@inheritDoc} */
        @Override
        public void showPeriods(boolean fromList, String text, MenuChoice... choices) {
            if (fromList) {
                lists.remove(new ListMessage(chat, messageId));
                Session previous = sessions.put(user, this);
                if (previous != null && previous != this && !previous.listScreen.showingEntries()) previous.hide();
            }
            show(text, choices);
        }

        /** {@inheritDoc} */
        @Override
        public void showListPage(String text, MenuChoice... choices) {
            Integer previous = messageId;
            show(text, choices);
            if (previous != null) lists.remove(new ListMessage(chat, previous));
            lists.put(new ListMessage(chat, messageId), this);
        }

        /**
         * Перечитує власний запис і відкриває нову картку або оновлює поточну.
         *
         * @param id ідентифікатор запису
         */
        @Override
        public void open(long id) {
            listScreen.clearInitialList();
            var result = service.findById(id, user);

            if (result.isEmpty()) {
                if (entryId == 0) listScreen.list(listScreen.days(), listScreen.page(), "Запис уже недоступний.\n");
                else missing();
                return;
            }

            if (entryId == 0) {
                new Session(user, chat).cardScreen.detail(result.get(), 0, "");

            } else {
                cardScreen.detail(result.get(), offset, "");
            }
        }

        /** Прибирає повідомлення екрана і пов’язаний стан, не видаляючи запис. */
        void hide() {
            if (folders != null && entryId != 0 && messageId != null) folders.cardHidden(user, messageId);
            if (entriesRequestId != null && lastEntriesButtonMessages.remove(chat, entriesRequestId)) {
                renderer.cleanup(chat, entriesRequestId);
            }
            if (listScreen.showingEntries()) lists.remove(new ListMessage(chat, messageId));
            renderer.cleanup(chat, messageId);
            sessions.remove(user, this);
            editors.remove(user, this);
            finishInput();
        }

        /**
         * Відкриває список із попереднім фільтром і сторінкою, якщо вони відомі.
         *
         * @param notice додаткове повідомлення для користувача; порожній рядок означає, що його немає
         */
        void backToList(String notice) {
            Session previous = sessions.get(user);
            if (previous != null && !previous.listScreen.showingEntries()) previous.hide();
            Session browser = new Session(user, chat);
            sessions.put(user, browser);
            browser.listScreen.list(previous == null ? 0 : previous.listScreen.days(), previous == null ? 0 : previous.listScreen.page(), notice);
        }

        /** Показує вибір поля для редагування наявного запису. */
        void edit() {
            controls(new MenuChoice("Змінити назву", () -> {
                        controls(new MenuChoice("Скасувати", () -> open(entryId)));
                        draft.editTitle(entryId);
                        tapHint = "Надішли нову назву повідомленням.";
                    }),
                    new MenuChoice("Змінити опис", () -> {
                        draft.editBody(entryId, cardEntry.getTitle());
                        tapHint = "Надішли опис, потім натисни «Зберегти».";
                    }),
                    new MenuChoice("Назад", cardScreen::actionMenu));
        }

        /** Показує кнопки скасування на поточній картці. */
        @Override
        public void showDraftCancel() {
            controls(new MenuChoice(ChatUi.CANCEL, draft::requestCancel));
        }

        /** Після скасування закриває новий запис або відновлює наявну картку. */
        @Override
        public void returnAfterCancel() {
            if (entryId == 0) hide();
            else open(entryId);
        }

        /**
         * Після збереження оновлює клавіатуру, папку й показує нову картку.
         *
         * @param saved збережений запис з ідентифікатором із бази
         * @param destination ідентифікатор папки призначення або {@code null} для запису без папки
         */
        @Override
        public void created(DiaryEntry saved, Long destination) {
            finishInput();
            sessions.remove(user, this);
            restoreKeyboard("Запис збережено.");
            if (folders != null) {
                try {
                    folders.refresh(user, destination);
                } catch (RuntimeException error) {
                    LOG.log(Level.WARNING, "Could not refresh folder after saving entry", error);
                }
            }
            cardScreen.detail(saved, 0, "");
        }

        /**
         * Намагається повернути головну клавіатуру, не блокуючи завершений сценарій.
         *
         * @param notice додаткове повідомлення для користувача; порожній рядок означає, що його немає
         */
        void restoreKeyboard(String notice) {
            try {
                ui.home(chat, notice);
            } catch (RuntimeException error) {
                LOG.log(Level.WARNING, "Could not restore main keyboard", error);
            }
        }

        /** Скидає дані введення та ключі дій цієї сесії. */
        void finishInput() {
            draft.resetInput();
            actions = Map.of();
            lastButtons = List.of();
        }

        /**
         * Після успішного оновлення показує нову картку й намагається зберегти попередню як знімок.
         * <p>
         * Відновлення клавіатури та кнопок старої картки не є частиною збереження в БД. Якщо редагування старого
         * повідомлення не вдалося, меню все одно намагається показати нову картку.
         *
         * @param updated чи знайшов і оновив сервіс запис власника
         * @param notice додаткове повідомлення для користувача; порожній рядок означає, що його немає
         */
        @Override
        public void afterUpdate(boolean updated, String notice) {
            finishInput();
            if (updated) {
                draft.cleanDraftMessages();
                Integer previousCard = messageId;
                messageId = null;
                // Оновлення в БД уже виконано: збої другорядних дій не блокують нову картку.
                updatePreviousCard(previousCard);
                restoreKeyboard(notice);
                try {
                    service.findById(entryId, user).ifPresentOrElse(
                            entry -> cardScreen.detail(entry, 0, ""), this::missing);
                } finally {
                    // Стара сесія не повинна приймати введення навіть після збою доставки.
                    editors.remove(user, this);
                }
            } else {
                missing();
            }
        }

        /**
         * Замінює дії попередньої картки без зміни її тексту; збій не скасовує оновлення.
         *
         * @param previousCard ID старої картки після збереження змін або {@code null}
         */
        private void updatePreviousCard(Integer previousCard) {
            if (previousCard == null) return;
            try {
                renderer.buttons(chat, previousCard,
                        List.of(new MessageGateway.Button("⚙️ Дії", CallbackData.SNAPSHOT_ACTIONS)));
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Could not update the previous card after saving", e);
            }
        }

        /**
         * Прив’язує ID продовжень до поточної картки й позиції читання.
         *
         * @param sent непорожній список ID надісланих продовжень у порядку показу
         */
        void registerParts(List<Integer> sent) {
            continuations.register(chat, messageId, user, entryId, offset, sent);
        }

        /** Запам’ятовує повідомлення, з якого можна підтвердити видалення. */
        void registerDeletePrompt() {
            deletePrompts.put(new ListMessage(chat, messageId), this);
        }

        /**
         * Прибирає продовження картки з указаним ID повідомлення.
         *
         * @param source ідентифікатор повідомлення, яке ініціювало дію
         */
        void clearParts(int source) {
            continuations.remove(chat, source);
        }

        /**
         * Знаходить підпис папки для запису поточного власника.
         *
         * @param folder ідентифікатор папки або {@code null}, якщо запис без папки
         * @return підпис розташування запису для поточного власника
         */
        String folderLabel(Long folder) {
            return location(user, folder);
        }

        /** Знімає статус активного редактора, якщо він належить цій сесії. */
        void releaseEditor() {
            editors.remove(user, this);
        }

        /**
         * Переприв’язує продовження, якщо Telegram видав новий ID картки.
         *
         * @param previous попередній ідентифікатор повідомлення картки
         */
        void transferContinuations(int previous) {
            continuations.transfer(chat, previous, messageId, user, entryId, offset);
        }

        /** Видаляє запис власника й показує результат. */
        void delete() {
            boolean deleted = service.deleteEntry(entryId, user);
            continuations.remove(chat, messageId);
            finishInput();
            editors.remove(user, this);
            if (deleted) {
                display("Запис видалено.", List.of(HIDE));
                backToList("");
            } else missing();
        }

        /** Закінчує редагування й повідомляє, що запис недоступний. */
        void missing() {
            finishInput();
            editors.remove(user, this);
            display("Запис уже недоступний.", List.of(HIDE));
        }

    }
}
