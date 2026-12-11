package com.diary.bot.entry;

import com.diary.bot.callback.CallbackAction;
import com.diary.bot.callback.CallbackData;
import com.diary.bot.command.BotCommand;
import com.diary.bot.folder.FolderMenu;
import com.diary.bot.routing.CommandRouter;
import com.diary.bot.routing.IncomingMessage;
import com.diary.bot.ui.ChatUi;
import com.diary.bot.ui.MessageGateway;
import com.diary.bot.ui.ScreenRenderer;
import com.diary.domain.DiaryEntry;
import com.diary.service.EntryService;
import com.diary.service.FolderService;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Маршрутизує дії зі списками, картками й чернетками у приватному чаті.
 * Стан списку й картки належить {@link EntryListSession} та {@link EntryCardSession}.
 * Меню перевіряє власника й повідомлення-джерело та передає подію потрібній сесії.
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
    public static boolean isEntriesButton(String text) {
        return RECENT_BUTTON.equals(text) || BUTTON_TEXT.equals(text);
    }

    private static final Logger LOG = Logger.getLogger(EntryMenu.class.getName());

    private final EntryListSession.Registry listSessions;
    private final ChatUi ui;
    private final FolderMenu folders;
    private final EntryService service;
    private final MessageGateway gateway;
    private final ScreenRenderer renderer;
    static final MessageGateway.Button HIDE = new MessageGateway.Button("Прибрати", CallbackData.HIDE);
    /**
     * Ключ підтвердження видалення. Один ID повідомлення недостатній, бо він належить конкретному чату.
     *
     * @param chat ідентифікатор чату
     * @param id ідентифікатор повідомлення всередині чату
     */
    private record CardMessage(long chat, int id) {}
    private final CardContinuations continuations;
    private final EntryCardActions cardActions;

    private final Map<CardMessage, EntryCardSession> deletePrompts = new HashMap<>();
    private final Map<Long, EntryCardSession> editors = new HashMap<>();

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
        this.listSessions = new EntryListSession.Registry(renderer);
        this.continuations = new CardContinuations(renderer);
        this.cardActions = new EntryCardActions(folders, renderer);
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
    String location(long user, Long folder) {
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
        for (EntryListSession list : listSessions.openLists()) {
            if (list.user == user && list.chat == chat && list.returnToFolders != null) list.hide();
        }
        EntryListSession current = listSessions.current(user);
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
        newCard(user, chat).cardScreen.detail(entry, 0, "");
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
        EntryListSession browser = sessionFor(new IncomingMessage(user, chat, NAME));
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
            for (EntryListSession list : listSessions.openLists()) {
                if (list.user == message.userId() && list.chat == message.chatId()) list.hide();
            }
        }
        EntryListSession browser = sessionFor(message);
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
    private EntryListSession sessionFor(IncomingMessage message) {
        restoreIdleCard(message.userId());
        EntryListSession old = listSessions.current(message.userId());
        if (old != null && !old.listScreen.showingEntries()) old.hide();
        EntryListSession next = newList(message.userId(), message.chatId());
        listSessions.setCurrent(message.userId(), next);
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
        EntryListSession session = sessionFor(message);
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
        EntryCardSession card = newCard(message.userId(), message.chatId());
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
        var key = new CardMessage(chat, source);
        EntryCardSession prompt = deletePrompts.get(key);
        if (prompt != null) return confirmCardDeletion(button, key, prompt);
        if (CallbackData.COLLAPSE.equals(data)) return collapseContinuation(button);

        EntryListSession browser = listSessions.current(user);
        EntryCardSession editor = editors.get(user);
        EntryListSession list = listSessions.find(chat, source);
        if (list != null && list.user != user) return null;

        MessageSession input = activeInput(user);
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
    private String confirmCardDeletion(ButtonPress button, CardMessage source, EntryCardSession prompt) {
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
    private void pressDraft(ButtonPress button, MessageSession input) {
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
    private void hideFromButton(ButtonPress button, MessageSession input, EntryListSession list, EntryListSession browser,
                                EntryCardSession editor) {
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
            if (matches(browser, chat, source)) listSessions.clearCurrent(user);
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
    private String pressCard(ButtonPress button, EntryCardSession editor) {
        if (matches(editor, button.chat(), button.source())) return null;
        var payload = CallbackData.parseCard(button.data());
        if (payload == null) return null;
        var result = service.findById(payload.id(), button.user());
        if (result.isEmpty()) return "Запис уже недоступний.";

        DiaryEntry entry = result.get();
        EntryCardSession card = newCard(button.user(), button.chat());
        card.messageId = button.source();
        card.entryId = payload.id();
        card.offset = CardText.start(entry.getContent(), payload.offset());
        card.cardEntry = entry;
        card.lastText = button.visibleText();
        if (editor != null && !matches(editor, button.chat(), button.source())) editor.open(editor.entryId);
        return cardActions.run(card, entry, payload, button.source());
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
    private String pressScreen(ButtonPress button, EntryListSession list, EntryListSession browser, EntryCardSession editor) {
        MessageSession target = matches(editor, button.chat(), button.source()) ? editor : browser;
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
        EntryCardSession editor = editors.get(user);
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
    private boolean matches(MessageSession session, long chat, int message) {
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
        MessageSession session = activeInput(message.userId());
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
    public void navigate(IncomingMessage message, Runnable action) {
        if (isEntriesButton(message.text()) && message.messageId() != null) {
            listSessions.rememberRequest(message.chatId(), message.messageId());
        }
        if (folders != null) folders.leaveInput(message.userId());
        MessageSession active = activeInput(message.userId());
        if (active != null) active.draft.confirmExit(action);
        else {
            EntryListSession browser = listSessions.current(message.userId());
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
    private MessageSession activeInput(long user) {
        MessageSession current = editors.get(user);
        if (current == null || !current.draft.active()) current = listSessions.current(user);
        return current != null && current.draft.active() ? current : null;
    }

    /**
     * Готує незалежну картку для користувача та чату; повідомлення створює екран.
     *
     * @param user власник запису
     * @param chat приватний чат
     * @return нова сесія картки
     */
    EntryCardSession newCard(long user, long chat) {
        return new EntryCardSession(this, user, chat, service, ui, renderer, continuations, folders != null);
    }

    /** @param card картка, яка показала кнопки активного редагування */
    void registerEditor(EntryCardSession card) { editors.put(card.user, card); }

    /** @param card картка, редактор якої завершився */
    void releaseEditor(EntryCardSession card) { editors.remove(card.user, card); }

    /** @param card картка, повідомлення якої тепер запитує підтвердження видалення */
    void registerDeletePrompt(EntryCardSession card) {
        deletePrompts.put(new CardMessage(card.chat, card.messageId), card);
    }

    /**
     * Повертає список до останнього періоду та сторінки, не закриваючи інші картки.
     *
     * @param user власник записів
     * @param chat чат, у якому відкривається список
     * @param notice повідомлення над списком або порожній рядок
     */
    void backToList(long user, long chat, String notice) {
        EntryListSession previous = listSessions.current(user);
        if (previous != null && !previous.listScreen.showingEntries()) previous.hide();
        EntryListSession browser = newList(user, chat);
        listSessions.setCurrent(user, browser);
        browser.listScreen.list(previous == null ? 0 : previous.listScreen.days(),
                previous == null ? 0 : previous.listScreen.page(), notice);
    }

    /**
     * Створює незалежну сесію для списку або введення нового запису.
     *
     * @param user власник записів
     * @param chat приватний чат
     * @return нова сесія, ще не прив’язана до повідомлення
     */
    private EntryListSession newList(long user, long chat) {
        return new EntryListSession(this, listSessions, user, chat, service, ui, renderer);
    }

    /**
     * Оновлює відкриту папку після збереження; помилка показу не скасовує запису.
     *
     * @param user власник запису
     * @param destination папка запису або {@code null}
     */
    void refreshFolderAfterCreation(long user, Long destination) {
        if (folders == null) return;
        try {
            folders.refresh(user, destination);
        } catch (RuntimeException error) {
            LOG.log(Level.WARNING, "Could not refresh folder after saving entry", error);
        }
    }

    /** Спільна робота з повідомленням і чернеткою; стан списку та картки зберігається окремо. */
    abstract static class MessageSession implements DraftFlow.View {
        final long user;
        final long chat;
        final ChatUi ui;
        final ScreenRenderer renderer;
        final DraftFlow draft;
        Map<String, Runnable> actions = Map.of();
        Integer messageId;
        String lastText;
        List<MessageGateway.Button> lastButtons = List.of();
        String tapHint;

        /**
         * Прив’язує повідомлення і введення до власника та приватного чату.
         *
         * @param user власник даних
         * @param chat чат Telegram
         * @param service сервіс записів, який використовує чернетка
         * @param ui контролер нижньої клавіатури
         * @param renderer засіб публікації екранів
         */
        MessageSession(long user, long chat, EntryService service, ChatUi ui, ScreenRenderer renderer) {
            this.user = user;
            this.chat = chat;
            this.ui = ui;
            this.renderer = renderer;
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
         * Готує кнопки та публікує текст або лише клавіатуру. Стан змінюється після успішного показу.
         *
         * @param text текст екрана
         * @param buttonsOnly чи залишити наявний текст повідомлення
         * @param choices дії поточного екрана
         */
        void render(String text, boolean buttonsOnly, MenuChoice... choices) {
            Map<String, Runnable> next = new HashMap<>();
            List<MessageGateway.Button> buttons = new ArrayList<>();
            for (MenuChoice choice : choices) {
                String key = CallbackData.screenKey();
                next.put(key, choice.action());
                buttons.add(new MessageGateway.Button(choice.label(), key, choice.sameRow()));
            }
            appendButtons(next, buttons);
            if (buttonsOnly) renderer.buttons(chat, messageId, buttons);
            else display(text, buttons);
            actions = next;
            lastButtons = buttons;
            draft.resetInput();
        }

        /**
         * Додає кнопки навігації тієї сесії, яка їх потребує.
         *
         * @param handlers дії поточного екрана
         * @param buttons кнопки в порядку показу
         */
        void appendButtons(Map<String, Runnable> handlers, List<MessageGateway.Button> buttons) { }

        /** @return чи треба запам’ятати початковий текст під час показу підказки */
        boolean preservesHintText() { return false; }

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
                String prompt = !preservesHintText() || lastText == null ? text : lastText + "\n\n" + text;
                String original = lastText;
                display(prompt, lastButtons);
                if (preservesHintText()) lastText = original;
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Could not update input hint", e);
            }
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

    }
}
