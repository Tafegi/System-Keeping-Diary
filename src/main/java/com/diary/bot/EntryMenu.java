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

    /** Розпізнає обидва текстові підписи кнопки списку. */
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
    private record ListMessage(long chat, int id) {}
    private final CardContinuations continuations;

    private final Map<ListMessage, Session> deletePrompts = new HashMap<>();
    private final Map<ListMessage, Session> lists = new HashMap<>();
    private final Map<Long, Session> sessions = new HashMap<>(); // список або створення
    private final Map<Long, Session> editors = new HashMap<>();  // активні кнопки однієї картки

    /** Створює меню з окремим контролером нижньої клавіатури. */
    public EntryMenu(EntryService service, MessageGateway gateway) {
        this(service, gateway, new ChatUi(gateway));
    }

    /** Створює меню зі спільним для команд контролером клавіатури. */
    public EntryMenu(EntryService service, MessageGateway gateway, ChatUi ui) {
        this(service, gateway, ui, null);
    }

    /** Створює меню із сервісом папок; без нього навігація папками недоступна. */
    public EntryMenu(EntryService service, MessageGateway gateway, ChatUi ui, FolderService folderService) {
        this.folders = folderService == null ? null : new FolderMenu(folderService, this, gateway, ui);
        this.ui = ui;
        this.service = service;
        this.gateway = gateway;
        this.renderer = new ScreenRenderer(gateway, ui);
        this.continuations = new CardContinuations(renderer);
    }

    /** Повертає меню папок, якщо його підключено під час запуску. */
    public FolderMenu folders() { return java.util.Objects.requireNonNull(folders); }

    /** Формує підпис розташування запису в дереві папок. */
    private String location(long user, Long folder) {
        return folder == null ? FolderMenu.UNFILED : folders().location(user, folder);
    }

    /** Закриває лише списки, відкриті з меню папок цього чату. */
    @Override public void closeFolderLists(long user, long chat) {
        // «Усі записи» передає повідомлення з FolderMenu до списку періодів.
        for (Session list : List.copyOf(lists.values())) {
            if (list.user == user && list.chat == chat && list.returnToFolders != null) list.hide();
        }
        Session current = sessions.get(user);
        if (current != null && current.chat == chat && current.returnToFolders != null) current.hide();
    }

    /** Відкриває окрему картку після читання запису власника. */
    @Override public void showCard(long user, long chat, long id) {
        DiaryEntry entry = service.findById(id, user)
                .orElseThrow(() -> new IllegalArgumentException("Запис уже недоступний."));
        new Session(user, chat).cardScreen.detail(entry, 0, "");
    }

    /** Замінює меню папок списком і зберігає спосіб повернення. */
    @Override public void showAll(long user, long chat, int source, IntConsumer returnToFolders) {
        Session browser = sessionFor(new IncomingMessage(user, chat, NAME));
        browser.messageId = source;
        browser.returnToFolders = returnToFolders;
        browser.listScreen.list(0, 0);
    }

    /** Починає створення запису в обраній папці або без папки. */
    @Override public void startInFolder(long user, long chat, Long folder) {
        startCreation(new IncomingMessage(user, chat, "/new"), null, null, folder);
    }

    /** {@inheritDoc} */
    @Override
    public String name() {
        return NAME;
    }

    /** Показує першу сторінку за весь час та залишає доступ до фільтрів. */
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

    /** Відновлює дії відкритої картки та виділяє нову сесію навігації або створення. */
    private Session sessionFor(IncomingMessage message) {
        restoreIdleCard(message.userId());
        Session old = sessions.get(message.userId());
        if (old != null && !old.listScreen.showingEntries()) old.hide();
        Session next = new Session(message.userId(), message.chatId());
        sessions.put(message.userId(), next);
        return next;
    }

    /** Відкриває чернетку: запитує назву або переходить до опису, якщо назву передано. */
    public void startCreation(IncomingMessage message, String title, String firstPart) {
        startCreation(message, title, firstPart, null);
    }

    private void startCreation(IncomingMessage message, String title, String firstPart, Long folder) {
        Session session = sessionFor(message);
        session.draft.destination(folder, location(session.user, folder));
        ui.clearHome(message.chatId());
        session.draft.remember(message);
        if (title == null) {
            session.draft.askTitle();
        } else {
            session.draft.beginBody(DraftFlow.Field.NEW_CONTENT, title, firstPart);
        }
    }

    /** Відкриває власний запис і готує чернетку заміни назви та опису. */
    public void startUpdate(IncomingMessage message, long id, String title, String firstPart) {
        restoreIdleCard(message.userId());
        var entry = service.findById(id, message.userId()).orElseThrow(
                () -> new IllegalArgumentException("Запис недоступний."));
        Session card = new Session(message.userId(), message.chatId());
        card.cardScreen.detail(entry, 0, "");
        card.draft.remember(message);
        card.draft.beginBody(DraftFlow.Field.REPLACE, title, firstPart);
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

    /** Дані одного натискання; {@code source} — ID повідомлення з кнопкою. */
    private record ButtonPress(long user, long chat, int source, String visibleText, String data) {}

    /**
     * Вибирає обробник у порядку пріоритетів. Підтвердження та продовження
     * мають пріоритет над звичайними кнопками; захист чернетки — над навігацією.
     *
     * @return підказка для Telegram або {@code null}, якщо підказка не потрібна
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

    /** Приймає лише дію власника з чинного екрана підтвердження видалення картки. */
    private String confirmCardDeletion(ButtonPress button, ListMessage source, Session prompt) {
        Runnable choice = prompt.actions.get(button.data());
        if (prompt.user != button.user() || choice == null) return null;
        if (activeInput(button.user()) != null) return "Спочатку заверши або скасуй поточне введення.";
        choice.run();
        deletePrompts.remove(source);
        return null;
    }

    /** Повертає картку на її сторінку через останнє продовження власника. */
    private String collapseContinuation(ButtonPress button) {
        var reading = continuations.position(button.chat(), button.source());
        if (reading == null || reading.owner() != button.user()) {
            return "Цю розгорнуту картку вже закрито.";
        }
        var view = new CallbackData.Card(reading.entry(), reading.offset(), CallbackAction.VIEW);
        return press(new ButtonPress(button.user(), button.chat(), reading.card(), "", view.format()));
    }

    /** Зберігає або скасовує чернетку лише з повідомлення її поточної підказки. */
    private void pressDraft(ButtonPress button, Session input) {
        if (input == null || input.chat != button.chat() || !input.draft.ownsPrompt(button.source())) return;
        if (CallbackData.DRAFT_SAVE.equals(button.data())) {
            input.draft.clearConfirmation();
            input.draft.saveBody();
        }
        if (CallbackData.DRAFT_CANCEL.equals(button.data())) input.draft.requestCancel();
    }

    /** Прибирає повідомлення та його продовження, не видаляючи дані щоденника. */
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

    /** Відновлює контекст картки з кнопки після перевірки власника запису. */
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

    /** Виконує дію картки; повний перегляд перед редагуванням або перенесенням згортається. */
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

    /** Виконує тимчасову дію лише для екрана, який зареєстрував її ключ. */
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

    /** Повертає звичайні кнопки картки, якщо редагування тексту ще не почалося. */
    private void restoreIdleCard(long user) {
        Session editor = editors.get(user);
        if (editor != null && !editor.draft.active()) editor.open(editor.entryId);
    }

    /** Перевіряє, чи відповідає повідомлення екрану сесії в тому самому чаті. */
    private boolean matches(Session session, long chat, int message) {
        return session != null && session.chat == chat && session.messageId != null
                && session.messageId == message;
    }

    /**
     * Приймає назву або дослівну частину опису. Введення опису завершує кнопка.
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
        Session session = editors.get(message.userId());
        if (session == null || !session.draft.active()) session = sessions.get(message.userId());

        if (session == null || session.chat != message.chatId()) {
            return false;
        }

        if (!session.draft.active()) return false;
        try {
            if (!ChatUi.CANCEL.equals(message.text())) session.draft.clearConfirmation();
            if (ChatUi.CANCEL.equals(message.text())) {
                renderer.cleanup(session.chat, message.messageId());
                session.draft.requestCancel();
            } else if (ChatUi.SAVE.equals(message.text()) && session.draft.awaitingTitle()) {
                renderer.cleanup(session.chat, message.messageId());
                session.hint("Спочатку введи назву запису.");
            } else if (ChatUi.SAVE.equals(message.text()) && session.draft.collectingBody()) {
                renderer.cleanup(session.chat, message.messageId());
                session.draft.saveBody();
            } else {
                session.draft.remember(message);
                session.draft.accept(message.text());
            }
        } catch (IllegalArgumentException e) {
            session.hint(e.getMessage());
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Entry input failed", e);
            session.hint(CommandRouter.GENERIC_ERROR_MESSAGE);
        }

        return true;
    }

    /** Виконує перехід або запитує підтвердження, якщо є незбережене введення. */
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

    /** Повертає сесію, що зараз приймає текст, надаючи перевагу редагуванню. */
    private Session activeInput(long user) {
        Session current = editors.get(user);
        if (current == null || !current.draft.active()) current = sessions.get(user);
        return current != null && current.draft.active() ? current : null;
    }

    /** Стан одного списку, картки або операції введення для власника і чату. */
    final class Session implements EntryListScreen.View {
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
        /** Прив’язує сесію до власника й приватного чату. */
        Session(long user, long chat) {
            this.user = user;
            this.chat = chat;
            this.cardScreen = new EntryCardScreen(this, renderer, folders != null);
            this.listScreen = new EntryListScreen(user, service, this);
            this.draft = new DraftFlow(this, service, ui, renderer);
        }

        /** Показує текст екрана та зареєстровані для нього дії. */
        void show(String text, MenuChoice... choices) {
            render(text, false, choices);
        }

        /** Оновлює лише кнопки картки й призначає її активним редактором. */
        void controls(MenuChoice... choices) {
            render(lastText, true, choices);
            editors.put(user, this);
        }

        /** Готує ключі поточного екрана й завершує попередній стан введення. */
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

        /** Надсилає новий екран або замінює вміст повідомлення екрана. */
        void display(String text, List<MessageGateway.Button> buttons) {
            messageId = renderer.menu(chat, messageId, text, buttons);
            lastText = text;
        }

        /** Показує помилку на поточному кроці, не відкидаючи чернетку. */
        void hint(String text) {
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

        /** Перечитує власний запис і відкриває нову картку або оновлює поточну. */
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

        /** Відкриває список із попереднім фільтром і сторінкою, якщо вони відомі. */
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
                        draft.editTitle();
                        tapHint = "Надішли нову назву повідомленням.";
                    }),
                    new MenuChoice("Змінити опис", () -> {
                        draft.beginBody(DraftFlow.Field.CONTENT, null, "");
                        tapHint = "Надішли опис, потім натисни «Зберегти».";
                    }),
                    new MenuChoice("Назад", cardScreen::actionMenu));
        }

        /** Показує кнопки скасування на поточній картці. */
        void showDraftCancel() {
            controls(new MenuChoice(ChatUi.CANCEL, draft::requestCancel));
        }

        /** Після скасування закриває новий запис або відновлює наявну картку. */
        void returnAfterCancel() {
            if (entryId == 0) hide();
            else open(entryId);
        }

        /** Після збереження оновлює клавіатуру, папку й показує нову картку. */
        void created(DiaryEntry saved, Long destination) {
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

        /** Намагається повернути головну клавіатуру, не блокуючи завершений сценарій. */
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

        /** Після успішного оновлення показує нову картку й намагається зберегти попередню як знімок. */
        void afterUpdate(boolean updated, String notice) {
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

        /** Замінює дії попередньої картки без зміни її тексту; збій не скасовує оновлення. */
        private void updatePreviousCard(Integer previousCard) {
            if (previousCard == null) return;
            try {
                renderer.buttons(chat, previousCard,
                        List.of(new MessageGateway.Button("⚙️ Дії", CallbackData.SNAPSHOT_ACTIONS)));
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Could not update the previous card after saving", e);
            }
        }

        /** Прив’язує ID продовжень до поточної картки й позиції читання. */
        void registerParts(List<Integer> sent) {
            continuations.register(chat, messageId, user, entryId, offset, sent);
        }

        /** Запам’ятовує повідомлення, з якого можна підтвердити видалення. */
        void registerDeletePrompt() {
            deletePrompts.put(new ListMessage(chat, messageId), this);
        }

        /** Прибирає продовження картки з указаним ID повідомлення. */
        void clearParts(int source) {
            continuations.remove(chat, source);
        }

        /** Знаходить підпис папки для запису поточного власника. */
        String folderLabel(Long folder) {
            return location(user, folder);
        }

        /** Знімає статус активного редактора, якщо він належить цій сесії. */
        void releaseEditor() {
            editors.remove(user, this);
        }

        /** Переприв’язує продовження, якщо Telegram видав новий ID картки. */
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
