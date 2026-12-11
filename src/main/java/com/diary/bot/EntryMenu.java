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
    private final Map<ListMessage, List<Integer>> continuations = new HashMap<>();

    private record ReadingPosition(long owner, int card, long entry, int offset) {}
    private final Map<ListMessage, ReadingPosition> lastParts = new HashMap<>();

    private void removeContinuations(long chat, int source) {
        var parts = continuations.remove(new ListMessage(chat, source));
        if (parts == null) return;
        lastParts.remove(new ListMessage(chat, parts.getLast()));
        parts.forEach(id -> renderer.cleanup(chat, id));
    }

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

    public EntryMenu(EntryService service, MessageGateway gateway, ChatUi ui, FolderService folderService) {
        this.folders = folderService == null ? null : new FolderMenu(folderService, this, gateway, ui);
        this.ui = ui;
        this.service = service;
        this.gateway = gateway;
        this.renderer = new ScreenRenderer(gateway, ui);
    }

    public FolderMenu folders() { return java.util.Objects.requireNonNull(folders); }

    private String location(long user, Long folder) {
        return folder == null ? FolderMenu.UNFILED : folders().location(user, folder);
    }

    @Override public void closeFolderLists(long user, long chat) {
        // «Усі записи» передає повідомлення з FolderMenu до списку періодів.
        for (Session list : List.copyOf(lists.values())) {
            if (list.user == user && list.chat == chat && list.returnToFolders != null) list.hide();
        }
        Session current = sessions.get(user);
        if (current != null && current.chat == chat && current.returnToFolders != null) current.hide();
    }

    @Override public void showCard(long user, long chat, long id) {
        DiaryEntry entry = service.findById(id, user)
                .orElseThrow(() -> new IllegalArgumentException("Запис уже недоступний."));
        new Session(user, chat).cardScreen.detail(entry, 0, "");
    }

    @Override public void showAll(long user, long chat, int source, IntConsumer returnToFolders) {
        Session browser = sessionFor(new IncomingMessage(user, chat, NAME));
        browser.messageId = source;
        browser.returnToFolders = returnToFolders;
        browser.listScreen.list(0, 0);
    }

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
        browser.listScreen.initialList = true;
    }

    /** Відновлює дії відкритої картки та виділяє нову сесію навігації або створення. */
    private Session sessionFor(IncomingMessage message) {
        restoreIdleCard(message.userId());
        Session old = sessions.get(message.userId());
        if (old != null && !old.listScreen.periodList) old.hide();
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
            hint = press(user, chat, source, visibleText, data);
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

    /** Перевіряє джерело натискання й обробляє дію; повертає необов’язкову підказку. */
    private String press(long user, long chat, int source, String visibleText, String data) {
        if (data == null) return null;
        var sourceKey = new ListMessage(chat, source);
        Session prompt = deletePrompts.get(sourceKey);
        if (prompt != null) {
            Runnable choice = prompt.actions.get(data);
            if (prompt.user == user && choice != null) {
                if (activeInput(user) != null) return "Спочатку заверши або скасуй поточне введення.";
                choice.run();
                deletePrompts.remove(sourceKey);
            }
            return null;
        }
        if (CallbackData.COLLAPSE.equals(data)) {
            var reading = lastParts.get(new ListMessage(chat, source));
            if (reading == null || reading.owner() != user) return "Цю розгорнуту картку вже закрито.";
            return press(user, chat, reading.card(), "", new CallbackData.Card(reading.entry(), reading.offset(), CallbackAction.VIEW).format());
        }
        Session browser = sessions.get(user);
        Session editor = editors.get(user);
        Session list = lists.get(new ListMessage(chat, source));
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
            if (input == null || input.chat != chat || !input.draft.ownsPrompt(source)) return null;
            if (CallbackData.DRAFT_SAVE.equals(data)) {
                input.draft.clearConfirmation();
                input.draft.saveBody();
            }
            if (CallbackData.DRAFT_CANCEL.equals(data)) input.draft.requestCancel();
            return null;
        }
        if (HIDE.data().equals(data)) {
            removeContinuations(chat, source);
            if (folders != null) folders.cardHidden(user, source);
            if (matches(input, chat, source)) {
                input.draft.requestCancel();
                return null;
            }
            if (list != null) {
                list.hide();
                return null;
            }
            renderer.hide(chat, source);
            if (matches(browser, chat, source)) sessions.remove(user);
            if (matches(editor, chat, source)) editors.remove(user);
            return null;
        }

        Session active = editor != null && editor.draft.active() ? editor : browser;
        if (active != null && active.draft.active() && !matches(active, chat, source)) {
            if (CallbackData.requestsCardInputExit(data)) {
                active.draft.confirmExit(() -> press(user, chat, source, visibleText, data));
            }
            return "Спочатку заверши або скасуй поточне введення.";
        }
        if (folders != null && CallbackData.isFolder(data)) return folders.press(user, chat, source, data);
        if (folders != null && folders.isNaming(user)) return "Заверши введення назви або натисни «Скасувати».";
        if (CallbackData.isCard(data)) {
            if (matches(editor, chat, source)) return null;
            var payload = CallbackData.parseCard(data);
            if (payload == null) return null;
            long id = payload.id();
            int offset = payload.offset();
            var result = service.findById(id, user);
            if (result.isEmpty()) return "Запис уже недоступний.";
            // Звичайна картка відновлюється за кнопкою навіть після перезапуску.
            Session card = new Session(user, chat);
            card.messageId = source;
            card.entryId = id;
            card.offset = CardText.start(result.get().getContent(), offset);
            card.cardEntry = result.get();
            card.lastText = visibleText;
            if (editor != null && !matches(editor, chat, source)) {
                // Не залишаємо застаріле меню вибору поля в попередній картці.
                editor.open(editor.entryId);
            }
            CallbackAction action = payload.action();
            if (action == CallbackAction.FULL_EDIT || action == CallbackAction.FULL_MOVE) {
                card.cardScreen.detail(result.get(), card.offset, "");
                action = action == CallbackAction.FULL_EDIT ? CallbackAction.EDIT : CallbackAction.MOVE;
            }
            switch (action) {
                case EDGE_FIRST -> { return "Це перша сторінка."; }
                case EDGE_LAST -> { return "Це остання сторінка."; }
                case FOLDER -> folders().openContaining(user, chat, result.get().getFolderId());
                case EXPAND -> card.cardScreen.expand();
                case EXPANDED_ACTIONS -> card.cardScreen.actionButtons(true);
                case EXPANDED_CLOSE -> renderer.buttons(chat, source, card.cardScreen.fullButtons());
                case MOVE -> {
                    card.cardScreen.detail(result.get(), card.offset, "");
                    folders().pick(user, chat, id, card.messageId, () -> card.open(id));
                }
                case VIEW -> card.cardScreen.detail(result.get(), offset, "");
                case ACTIONS -> card.cardScreen.actionMenu();
                case EDIT -> card.edit();
                case DELETE, FULL_DELETE -> card.cardScreen.confirmDelete(action == CallbackAction.FULL_DELETE);
                case LIST -> card.backToList("");
                default -> { }
            }
            return null;
        }
        Session target = matches(editor, chat, source) ? editor : browser;
        if (list != null) target = list;
        if (!matches(target, chat, source)) return null;
        var action = target.actions.get(data);
        if (action == null) return null;
        if (target == browser && !target.draft.active()) restoreIdleCard(user);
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

    /** Крок введення: нова назва, новий опис або зміна полів наявного запису. */
    /** Підпис кнопки та дія, доступна лише на екрані, де її створено. */
    record Choice(String label, Runnable action, boolean sameRow) {
        Choice(String label, Runnable action) { this(label, action, false); }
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
            if (browser != null && (!browser.listScreen.periodList || browser.listScreen.initialList)) browser.hide();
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
    final class Session {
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
            this.listScreen = new EntryListScreen(this, service);
            this.draft = new DraftFlow(this, service, ui, renderer);
        }

        /** Показує текст екрана та зареєстровані для нього дії. */
        void show(String text, Choice... choices) {
            render(text, false, choices);
        }

        /** Оновлює лише кнопки картки й призначає її активним редактором. */
        void controls(Choice... choices) {
            render(lastText, true, choices);
            editors.put(user, this);
        }

        /** Готує ключі поточного екрана й завершує попередній стан введення. */
        void render(String text, boolean buttonsOnly, Choice... choices) {
            Map<String, Runnable> next = new HashMap<>();
            List<MessageGateway.Button> buttons = new ArrayList<>();

            for (Choice choice : choices) {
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
            } else if (listScreen.periodList) buttons.add(HIDE);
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

        void leaveListForPeriods() {
            lists.remove(new ListMessage(chat, messageId));
            listScreen.periodList = false;
            Session previous = sessions.put(user, this);
            if (previous != null && previous != this && !previous.listScreen.periodList) previous.hide();
        }

        void registerList(Integer previous) {
            if (previous != null) lists.remove(new ListMessage(chat, previous));
            lists.put(new ListMessage(chat, messageId), this);
        }

        /** Перечитує власний запис і відкриває нову картку або оновлює поточну. */
        void open(long id) {
            listScreen.initialList = false;
            var result = service.findById(id, user);

            if (result.isEmpty()) {
                if (entryId == 0) listScreen.list(listScreen.days, listScreen.page, "Запис уже недоступний.\n");
                else missing();
                return;
            }

            if (entryId == 0) {
                new Session(user, chat).cardScreen.detail(result.get(), 0, "");

            } else {
                cardScreen.detail(result.get(), offset, "");
            }
        }

        // 1800 кодових точок займають до 3600 одиниць UTF-16. Решта — для заголовка і статусу.
        /** Прибирає повідомлення екрана і пов’язаний стан, не видаляючи запис. */
        void hide() {
            if (folders != null && entryId != 0 && messageId != null) folders.cardHidden(user, messageId);
            if (entriesRequestId != null && lastEntriesButtonMessages.remove(chat, entriesRequestId)) {
                renderer.cleanup(chat, entriesRequestId);
            }
            if (listScreen.periodList) lists.remove(new ListMessage(chat, messageId));
            renderer.cleanup(chat, messageId);
            sessions.remove(user, this);
            editors.remove(user, this);
            finishInput();
        }

        /** Відкриває список із попереднім фільтром і сторінкою, якщо вони відомі. */
        void backToList(String notice) {
            Session previous = sessions.get(user);
            if (previous != null && !previous.listScreen.periodList) previous.hide();
            Session browser = new Session(user, chat);
            sessions.put(user, browser);
            browser.listScreen.list(previous == null ? 0 : previous.listScreen.days, previous == null ? 0 : previous.listScreen.page, notice);
        }

        /** Показує вибір поля для редагування наявного запису. */
        void edit() {
            controls(new Choice("Змінити назву", () -> {
                        controls(new Choice("Скасувати", () -> open(entryId)));
                        draft.editTitle();
                        tapHint = "Надішли нову назву повідомленням.";
                    }),
                    new Choice("Змінити опис", () -> {
                        draft.beginBody(DraftFlow.Field.CONTENT, null, "");
                        tapHint = "Надішли опис, потім натисни «Зберегти».";
                    }),
                    new Choice("Назад", cardScreen::actionMenu));
        }

        void showDraftCancel() {
            controls(new Choice(ChatUi.CANCEL, draft::requestCancel));
        }

        void returnAfterCancel() {
            if (entryId == 0) hide();
            else open(entryId);
        }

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

        void registerParts(List<Integer> sent) {
            continuations.put(new ListMessage(chat, messageId), sent);
            lastParts.put(new ListMessage(chat, sent.getLast()), new ReadingPosition(user, messageId, entryId, offset));
        }

        void registerDeletePrompt() {
            deletePrompts.put(new ListMessage(chat, messageId), this);
        }

        void clearParts(int source) {
            removeContinuations(chat, source);
        }

        String folderLabel(Long folder) {
            return location(user, folder);
        }

        void releaseEditor() {
            editors.remove(user, this);
        }

        // Telegram може замінити недоступне для редагування повідомлення новим.
        void transferContinuations(int previous) {
            if (previous == messageId) return;
            var parts = continuations.remove(new ListMessage(chat, previous));
            if (parts != null) {
                continuations.put(new ListMessage(chat, messageId), parts);
                lastParts.put(new ListMessage(chat, parts.getLast()), new ReadingPosition(user, messageId, entryId, offset));
            }
        }

        /** Видаляє запис власника й показує результат. */
        void delete() {
            boolean deleted = service.deleteEntry(entryId, user);
            removeContinuations(chat, messageId);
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
