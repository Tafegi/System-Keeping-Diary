package com.diary.bot;

import com.diary.bot.command.BotCommand;
import com.diary.domain.DiaryEntry;
import com.diary.service.EntryService;
import com.diary.repository.FolderRepository;
import java.util.function.IntConsumer;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Керує списками, картками та чернетками особистого щоденника у приватному чаті.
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

    private static final DateTimeFormatter CARD_TIME = DateTimeFormatter.ofPattern("dd.MM.uuuu 'о' HH:mm");
    private static final int PAGE_SIZE = 5;
    private static final DateTimeFormatter BUTTON_DATE_FORMAT = DateTimeFormatter.ofPattern("dd.MM.uuuu");
    private static final Logger LOG = Logger.getLogger(EntryMenu.class.getName());

    private final Map<Long, Integer> lastEntriesButtonMessages = new HashMap<>();
    private final ChatUi ui;
    private final FolderMenu folders;
    private final EntryService service;
    private final MessageGateway gateway;
    private static final MessageGateway.Button HIDE = new MessageGateway.Button("Прибрати", CallbackData.HIDE);
    private record ListMessage(long chat, int id) {}
    private final Map<ListMessage, List<Integer>> continuations = new HashMap<>();

    private record ReadingPosition(long owner, int card, long entry, int offset) {}
    private final Map<ListMessage, ReadingPosition> lastParts = new HashMap<>();

    private void removeContinuations(long chat, int source) {
        var parts = continuations.remove(new ListMessage(chat, source));
        if (parts == null) return;
        lastParts.remove(new ListMessage(chat, parts.getLast()));
        parts.forEach(id -> ui.remove(chat, id));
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

    public EntryMenu(EntryService service, MessageGateway gateway, ChatUi ui, FolderRepository repository) {
        this.folders = repository == null ? null : new FolderMenu(repository, this, gateway, ui);
        this.ui = ui;
        this.service = service;
        this.gateway = gateway;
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
        new Session(user, chat).detail(entry, 0, "");
    }

    @Override public void showAll(long user, long chat, int source, IntConsumer returnToFolders) {
        Session browser = sessionFor(new IncomingMessage(user, chat, NAME));
        browser.messageId = source;
        browser.returnToFolders = returnToFolders;
        browser.list(0, 0);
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
        browser.list(0, 0);
        browser.initialList = true;
    }

    /** Відновлює дії відкритої картки та виділяє нову сесію навігації або створення. */
    private Session sessionFor(IncomingMessage message) {
        restoreIdleCard(message.userId());
        Session old = sessions.get(message.userId());
        if (old != null && !old.periodList) old.hide();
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
        session.destination = folder;
        session.destinationLabel = location(session.user, folder);
        ui.clearHome(message.chatId());
        session.remember(message);
        if (title == null) {
            session.titlePrompt = ui.askTitle(session.chat, session.destinationLabel);
            session.field = Field.NEW_TITLE;
        } else {
            session.beginBody(Field.NEW_CONTENT, title, firstPart);
        }
    }

    /** Відкриває власний запис і готує чернетку заміни назви та опису. */
    public void startUpdate(IncomingMessage message, long id, String title, String firstPart) {
        restoreIdleCard(message.userId());
        var entry = service.findById(id, message.userId()).orElseThrow(
                () -> new IllegalArgumentException("Запис недоступний."));
        Session card = new Session(message.userId(), message.chatId());
        card.detail(entry, 0, "");
        card.remember(message);
        card.beginBody(Field.REPLACE, title, firstPart);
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
        if (input != null && input.confirmation != null && input.confirmation == source && input.chat == chat) {
            Runnable action = input.pending;
            input.clearConfirmation();
            if (CallbackData.DISCARD.equals(data)) {
                input.cancel();
                if (action != null) action.run();
            }
            return null;
        }
        if (CallbackData.SNAPSHOT_ACTIONS.equals(data)) {
            gateway.editButtons(chat, source, List.of(HIDE));
            return null;
        }
        if (CallbackData.isDraft(data)) {
            if (input == null || input.chat != chat || input.body == null
                    || !Integer.valueOf(source).equals(input.prompt)) return null;
            if (CallbackData.DRAFT_SAVE.equals(data)) {
                input.clearConfirmation();
                input.saveBody();
            }
            if (CallbackData.DRAFT_CANCEL.equals(data)) input.requestCancel();
            return null;
        }
        if (HIDE.data().equals(data)) {
            removeContinuations(chat, source);
            if (folders != null) folders.cardHidden(user, source);
            if (matches(input, chat, source)) {
                input.requestCancel();
                return null;
            }
            if (list != null) {
                list.hide();
                return null;
            }
            gateway.hideMessage(chat, source);
            if (matches(browser, chat, source)) sessions.remove(user);
            if (matches(editor, chat, source)) editors.remove(user);
            return null;
        }

        Session active = editor != null && editor.field != null ? editor : browser;
        if (active != null && active.field != null && !matches(active, chat, source)) {
            if (CallbackData.requestsCardInputExit(data)) {
                active.confirmExit(() -> press(user, chat, source, visibleText, data));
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
                card.detail(result.get(), card.offset, "");
                action = action == CallbackAction.FULL_EDIT ? CallbackAction.EDIT : CallbackAction.MOVE;
            }
            switch (action) {
                case EDGE_FIRST -> { return "Це перша сторінка."; }
                case EDGE_LAST -> { return "Це остання сторінка."; }
                case FOLDER -> folders().openContaining(user, chat, result.get().getFolderId());
                case EXPAND -> card.expand();
                case EXPANDED_ACTIONS -> card.actionButtons(true);
                case EXPANDED_CLOSE -> gateway.editButtons(chat, source, card.fullButtons());
                case MOVE -> {
                    card.detail(result.get(), card.offset, "");
                    folders().pick(user, chat, id, card.messageId, () -> card.open(id));
                }
                case VIEW -> card.detail(result.get(), offset, "");
                case ACTIONS -> card.actionMenu();
                case EDIT -> card.edit();
                case DELETE, FULL_DELETE -> card.confirmDelete(action == CallbackAction.FULL_DELETE);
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
        if (target == browser && target.field == null) restoreIdleCard(user);
        action.run();
        String hint = target.tapHint;
        target.tapHint = null;
        return hint;
    }

    /** Повертає звичайні кнопки картки, якщо редагування тексту ще не почалося. */
    private void restoreIdleCard(long user) {
        Session editor = editors.get(user);
        if (editor != null && editor.field == null) editor.open(editor.entryId);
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
        if (session == null || session.field == null) session = sessions.get(message.userId());

        if (session == null || session.chat != message.chatId()) {
            return false;
        }

        if (session.field == null) return false;
        try {
            if (!ChatUi.CANCEL.equals(message.text())) session.clearConfirmation();
            if (ChatUi.CANCEL.equals(message.text())) {
                ui.remove(session.chat, message.messageId());
                session.requestCancel();
            } else if (ChatUi.SAVE.equals(message.text()) && session.field == Field.NEW_TITLE) {
                ui.remove(session.chat, message.messageId());
                session.hint("Спочатку введи назву запису.");
            } else if (ChatUi.SAVE.equals(message.text()) && session.body != null) {
                ui.remove(session.chat, message.messageId());
                session.saveBody();
            } else {
                session.remember(message);
                session.accept(message.text());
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
    private enum Field {
        NEW_TITLE, NEW_CONTENT, TITLE, CONTENT, REPLACE
    }

    /** Підпис кнопки та дія, доступна лише на екрані, де її створено. */
    private record Choice(String label, Runnable action, boolean sameRow) {
        Choice(String label, Runnable action) { this(label, action, false); }
    }

    /** Формує підпис з датою, крім списку «За сьогодні», де дата однакова. */
    private static String entryButtonLabel(DiaryEntry entry, int period) {
        if (period == 1) {
            return entry.getTitle();
        }

        return entry.getTitle() + " · " + entry.getDate().format(BUTTON_DATE_FORMAT);
    }

    /** Виконує перехід або запитує підтвердження, якщо є незбережене введення. */
    void navigate(IncomingMessage message, Runnable action) {
        if (isEntriesButton(message.text()) && message.messageId() != null) {
            Integer previous = lastEntriesButtonMessages.put(message.chatId(), message.messageId());
            if (!message.messageId().equals(previous)) ui.remove(message.chatId(), previous);
        }
        if (folders != null) folders.leaveInput(message.userId());
        Session active = activeInput(message.userId());
        if (active != null) active.confirmExit(action);
        else {
            Session browser = sessions.get(message.userId());
            if (browser != null && (!browser.periodList || browser.initialList)) browser.hide();
            restoreIdleCard(message.userId());
            action.run();
        }
    }

    /** Повертає сесію, що зараз приймає текст, надаючи перевагу редагуванню. */
    private Session activeInput(long user) {
        Session current = editors.get(user);
        if (current == null || current.field == null) current = sessions.get(user);
        return current != null && current.field != null ? current : null;
    }

    /** Стан одного списку, картки або операції введення для власника і чату. */
    private final class Session {
        Long destination;
        String destinationLabel;
        IntConsumer returnToFolders;
        final long user;
        final long chat;

        Map<String, Runnable> actions = Map.of();
        Integer entriesRequestId;
        boolean initialList;
        boolean periodList;
        int days;
        long page;
        Integer messageId;
        String lastText;
        List<MessageGateway.Button> lastButtons = List.of();
        String title;
        StringBuilder body;
        long entryId;
        int offset;
        DiaryEntry cardEntry;
        String tapHint;
        Field field;
        Integer keyboardPrompt;
        int partCount;
        Integer titlePrompt;
        Integer prompt;
        Integer confirmation;
        Runnable pending;
        final List<Integer> inputs = new ArrayList<>();

        /** Запам’ятовує повідомлення чернетки для прибирання після завершення. */
        void remember(IncomingMessage message) {
            if (message.messageId() != null) inputs.add(message.messageId());
        }

        /** Додає підтвердження й відкладає перехід до рішення користувача. */
        void confirmExit(Runnable action) {
            pending = action;
            if (confirmation != null) return;
            confirmation = gateway.sendMenu(chat, "Відкинути незбережені зміни?",
                    List.of(new MessageGateway.Button("Продовжити запис", CallbackData.CONTINUE),
                            new MessageGateway.Button("Відкинути чернетку", CallbackData.DISCARD, true)));
        }

        /** Прибирає підтвердження та скидає відкладений перехід. */
        void clearConfirmation() {
            ui.remove(chat, confirmation);
            confirmation = null;
            pending = null;
        }

        /** Прибирає введені повідомлення й підказки поточної чернетки. */
        void cleanDraftMessages() {
            inputs.forEach(id -> ui.remove(chat, id));
            inputs.clear();
            ui.remove(chat, titlePrompt);
            titlePrompt = null;
            clearPrompts();
        }

        /** Прибирає підказки опису та запит підтвердження. */
        void clearPrompts() {
            ui.remove(chat, keyboardPrompt);
            keyboardPrompt = null;
            ui.remove(chat, prompt);
            prompt = null;
            clearConfirmation();
        }

        /** Обидві кнопки скасування проходять однакову перевірку незбереженого введення. */
        void requestCancel() {
            if (title != null || (body != null && !body.isEmpty())) confirmExit(null);
            else cancel();
        }

        void cancel() {
            cleanDraftMessages();
            if (entryId == 0) hide();
            else open(entryId);
            ui.home(chat);
        }

        /** Показує дії картки, не змінюючи текст запису. */
        void actionMenu() {
            actionButtons(false);
        }

        void actionButtons(boolean full) {
            // Leaving the field picker returns to stateless card buttons.
            editors.remove(user, this);
            gateway.editButtons(chat, messageId, actionRows(full));
        }

        List<MessageGateway.Button> actionRows(boolean full) {
            List<MessageGateway.Button> rows = new ArrayList<>();
            rows.add(link("✏️ Редагувати", offset, full ? CallbackAction.FULL_EDIT : CallbackAction.EDIT));
            if (folders != null) {
                rows.add(link("📁 Перемістити", offset, full ? CallbackAction.FULL_MOVE : CallbackAction.MOVE, true));
                rows.add(link("До папки", offset, CallbackAction.FOLDER));
            }
            rows.add(new MessageGateway.Button("Сховати з чату", HIDE.data(), folders != null));
            rows.add(link("🗑 Видалити запис", offset, full ? CallbackAction.FULL_DELETE : CallbackAction.DELETE));
            rows.add(link("Закрити дії", offset, full ? CallbackAction.EXPANDED_CLOSE : CallbackAction.VIEW));
            return rows;
        }

        /** Прив’язує сесію до власника й приватного чату. */
        Session(long user, long chat) {
            this.user = user;
            this.chat = chat;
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
            } else if (periodList) buttons.add(HIDE);
            else if (!buttonsOnly && entryId == 0) {
                String close = CallbackData.screenKey();
                next.put(close, this::hide);
                buttons.add(new MessageGateway.Button("Закрити меню", close));
            }
            if (buttonsOnly) gateway.editButtons(chat, messageId, buttons);
            else display(text, buttons);
            actions = next;
            lastButtons = buttons;
            field = null;
            body = null;
            title = null;
        }

        /** Надсилає новий екран або замінює вміст повідомлення екрана. */
        void display(String text, List<MessageGateway.Button> buttons) {
            if (messageId == null) {
                messageId = gateway.sendMenu(chat, text, buttons);
            } else {
                messageId = gateway.editMenu(chat, messageId, text, buttons);
            }
            lastText = text;
        }

        /** Показує помилку на поточному кроці, не відкидаючи чернетку. */
        void hint(String text) {
            if (field != Field.NEW_TITLE && prompt != null) {
                updateBodyPrompt(text);
                return;
            }
            if (field == Field.NEW_TITLE) {
                Integer previous = titlePrompt;
                titlePrompt = gateway.sendKeyboard(chat, text, ChatUi.SAVE, ChatUi.CANCEL);
                ui.remove(chat, previous);
                return;
            }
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

        /** Відкриває вибір проміжку: сьогодні, сім днів, тридцять днів або весь час. */
        void periods() {
            if (periodList) {
                lists.remove(new ListMessage(chat, messageId));
                periodList = false;
                Session previous = sessions.put(user, this);
                if (previous != null && previous != this && !previous.periodList) previous.hide();
            }
            show("За який період показати записи?",
                    new Choice("За сьогодні", () -> list(1, 0)),
                    new Choice("За тиждень", () -> list(7, 0)),
                    new Choice("За місяць", () -> list(30, 0)),
                    new Choice("За весь час", () -> list(0, 0)));
        }

        /** Показує задану сторінку без додаткового повідомлення. */
        void list(int period, long number) {
            list(period, number, "");
        }

        /** Завантажує до шести записів і показує п’ять із навігацією за потреби. */
        void list(int period, long number, String notice) {
            initialList = false;
            var entries = service.findPage(
                    user, period, number * PAGE_SIZE, PAGE_SIZE + 1
            );

            if (entries.isEmpty() && number > 0) {
                list(period, 0, notice);
                return;
            }

            List<Choice> buttons = new ArrayList<>();

            var visibleEntries = entries.stream().limit(PAGE_SIZE).toList();
            Map<String, Integer> labelCounts = new HashMap<>();
            for (DiaryEntry entry : visibleEntries) {
                labelCounts.merge(entryButtonLabel(entry, period), 1, Integer::sum);
            }

            for (DiaryEntry entry : visibleEntries) {
                long id = entry.getId();
                String label = entryButtonLabel(entry, period);
                if (labelCounts.get(label) > 1) {
                    label += " · №" + id;
                }
                buttons.add(new Choice(label, () -> open(id)));
            }

            if (number > 0) {
                buttons.add(new Choice("← Попередня", () -> list(period, number - 1)));
            }

            if (entries.size() > PAGE_SIZE) {
                buttons.add(new Choice("Наступна →", () -> list(period, number + 1)));
            }

            buttons.add(new Choice("Період", this::periods));

            String heading = switch (period) {
                case 1 -> "Записи за сьогодні";
                case 7 -> "Записи за тиждень";
                case 30 -> "Записи за місяць";
                default -> "Записи за весь час";
            };
            String text = heading + " · сторінка " + (number + 1);
            if (entries.isEmpty()) {
                text = heading + (period == 0 ? "\nНатисни «✍️ Додати запис», щоб створити перший запис."
                        : "\nЗа цей період записів немає.");
            }

            Integer previous = messageId;
            periodList = true;
            show(notice + text, buttons.toArray(Choice[]::new));
            if (previous != null) lists.remove(new ListMessage(chat, previous));
            lists.put(new ListMessage(chat, messageId), this);
            days = period;
            page = number;
        }

        /** Перечитує власний запис і відкриває нову картку або оновлює поточну. */
        void open(long id) {
            initialList = false;
            var result = service.findById(id, user);

            if (result.isEmpty()) {
                if (entryId == 0) list(days, page, "Запис уже недоступний.\n");
                else missing();
                return;
            }

            if (entryId == 0) {
                new Session(user, chat).detail(result.get(), 0, "");

            } else {
                detail(result.get(), offset, "");
            }
        }

        // 1800 кодових точок займають до 3600 одиниць UTF-16. Решта — для заголовка і статусу.
        /** Показує дату створення, дату зміни за наявності та одну частину довгого опису. */
        void detail(DiaryEntry entry, int offset, String notice) {
            entryId = entry.getId();
            String content = entry.getContent();
            cardEntry = entry;
            var page = CardText.pageAt(content, offset);
            this.offset = page.start();
            int end = page.end();
            String pageText = content.substring(this.offset, end);
            List<MessageGateway.Button> buttons = new ArrayList<>();
            if (page.total() > 1) {
                pageText += "\n\nСторінка " + page.number() + " з " + page.total();
                buttons.add(link("← Попередня", page.previous(), this.offset == 0 ? CallbackAction.EDGE_FIRST : CallbackAction.VIEW));
                buttons.add(link("Наступна →", end, end == content.length() ? CallbackAction.EDGE_LAST : CallbackAction.VIEW, true));
                buttons.add(link("📖 Показати весь запис", this.offset, CallbackAction.EXPAND));
            }
            buttons.add(link("⚙️ Дії", this.offset, CallbackAction.ACTIONS));
            Integer old = messageId;
            drawCard(notice, pageText, buttons);
            if (old != null) removeContinuations(chat, old);
            finishInput();
            editors.remove(user, this);
        }

        String heading(String notice) {
            DiaryEntry entry = cardEntry;
            String prefix = notice.isEmpty() ? "" : notice + "\n\n";
            String timestamps = "Створено: " + CARD_TIME.format(entry.getCreatedAt());
            if (entry.getUpdatedAt() != null) {
                timestamps += "\nОстання зміна: " + CARD_TIME.format(entry.getUpdatedAt().atZone(EntryService.DIARY_ZONE));
            }
            String folder = entry.getFolderId() == null ? "Без папки" : location(user, entry.getFolderId());
            return prefix + entry.getTitle() + "\n" + timestamps + "\n📁 Папка: " + folder + "\n\n";
        }

        void drawCard(String notice, String bodyText, List<MessageGateway.Button> buttons) {
            drawWithHeading(heading(notice), notice.isEmpty() ? 0 : notice.length() + 2, bodyText, buttons);
        }

        void drawWithHeading(String heading, int titleStart, String bodyText, List<MessageGateway.Button> buttons) {
            String text = heading + bodyText;
            messageId = gateway.card(chat, messageId, text, titleStart, cardEntry.getTitle().length(), buttons);
            lastText = text;
        }

        List<MessageGateway.Button> fullButtons() {
            return List.of(link("Згорнути запис", offset, CallbackAction.VIEW), link("⚙️ Дії", offset, CallbackAction.EXPANDED_ACTIONS));
        }

        void expand() {
            String content = cardEntry.getContent();
            String header = heading("");
            int firstEnd = CardText.chunkEnd(content, 0, CardText.MESSAGE_LIMIT - header.length());
            String continuationHeader = "Продовження запису\n\n";
            List<Integer> sent = new ArrayList<>();
            int original = messageId;
            try {
                for (int start = firstEnd; start < content.length();) {
                    int end = CardText.chunkEnd(content, start, CardText.MESSAGE_LIMIT - continuationHeader.length());
                    var button = end == content.length() ? new MessageGateway.Button("Згорнути запис", CallbackData.COLLAPSE) : HIDE;
                    sent.add(gateway.sendMenu(chat, continuationHeader + content.substring(start, end), List.of(button)));
                    start = end;
                }
                drawWithHeading(header, 0, content.substring(0, firstEnd), fullButtons());
            } catch (RuntimeException error) {
                sent.forEach(id -> ui.remove(chat, id));
                throw error;
            }
            removeContinuations(chat, original);
            if (!sent.isEmpty()) {
                continuations.put(new ListMessage(chat, messageId), sent);
                lastParts.put(new ListMessage(chat, sent.getLast()), new ReadingPosition(user, messageId, entryId, offset));
            }
        }

        /** Створює кнопку картки з ідентифікатором запису, позицією та дією. */
        MessageGateway.Button link(String label, int position, CallbackAction action) {
            return link(label, position, action, false);
        }

        MessageGateway.Button link(String label, int position, CallbackAction action, boolean sameRow) {
            return new MessageGateway.Button(label, new CallbackData.Card(entryId, position, action).format(), sameRow);
        }

        /** Прибирає повідомлення екрана і пов’язаний стан, не видаляючи запис. */
        void hide() {
            if (folders != null && entryId != 0 && messageId != null) folders.cardHidden(user, messageId);
            if (entriesRequestId != null && lastEntriesButtonMessages.remove(chat, entriesRequestId)) {
                ui.remove(chat, entriesRequestId);
            }
            if (periodList) lists.remove(new ListMessage(chat, messageId));
            ui.remove(chat, messageId);
            sessions.remove(user, this);
            editors.remove(user, this);
            finishInput();
        }

        /** Відкриває список із попереднім фільтром і сторінкою, якщо вони відомі. */
        void backToList(String notice) {
            Session previous = sessions.get(user);
            if (previous != null && !previous.periodList) previous.hide();
            Session browser = new Session(user, chat);
            sessions.put(user, browser);
            browser.list(previous == null ? 0 : previous.days, previous == null ? 0 : previous.page, notice);
        }

        /** Показує вибір поля для редагування наявного запису. */
        void edit() {
            controls(new Choice("Змінити назву", () -> {
                        controls(new Choice("Скасувати", () -> open(entryId)));
                        field = Field.TITLE;
                        tapHint = "Надішли нову назву повідомленням.";
                    }),
                    new Choice("Змінити опис", () -> {
                        beginBody(Field.CONTENT, null, "");
                        tapHint = "Надішли опис, потім натисни «Зберегти».";
                    }),
                    new Choice("Назад", this::actionMenu));
        }

        /** Перевіряє назву та починає збирати частини опису з явним збереженням. */
        void beginBody(Field mode, String newTitle, String initial) {
            if (newTitle != null && (newTitle.isBlank() || newTitle.lines().count() != 1
                    || newTitle.length() > DiaryEntry.MAX_TITLE_LENGTH)) {
                throw new IllegalArgumentException("Введи назву одним рядком до "
                        + DiaryEntry.MAX_TITLE_LENGTH + " символів.");
            }
            if (entryId != 0) controls(new Choice(ChatUi.CANCEL, this::requestCancel));
            if (titlePrompt == null) {
                String caption = newTitle != null ? newTitle : cardEntry.getTitle();
                keyboardPrompt = ui.draftKeyboard(chat, caption);
            }
            ui.remove(chat, prompt);
            prompt = null;
            field = mode;
            title = newTitle;
            body = new StringBuilder(initial);
            partCount = initial.isEmpty() ? 0 : 1;
            updateBodyPrompt("");
        }

        /** Показує кількість отриманих частин, підказку та дії чернетки. */
        void updateBodyPrompt(String hint) {
            String text = "Надішли текст одним або кількома повідомленнями. Коли закінчиш, натисни «Зберегти».";
            if (destinationLabel != null) text += "\nМісце збереження: " + destinationLabel;
            text += "\nОтримано частин: " + partCount;
            if (!hint.isEmpty()) text += "\n" + hint;
            var buttons = List.of(new MessageGateway.Button(ChatUi.SAVE, CallbackData.DRAFT_SAVE),
                    new MessageGateway.Button(ChatUi.CANCEL, CallbackData.DRAFT_CANCEL));
            prompt = prompt == null ? gateway.sendMenu(chat, text, buttons)
                    : gateway.editMenu(chat, prompt, text, buttons);
        }

        /** Обробляє назву або додає частину опису, не втрачаючи внутрішні переноси. */
        void accept(String text) {
            if (field == Field.NEW_TITLE) {
                beginBody(Field.NEW_CONTENT, text.strip(), "");
            } else if (field == Field.TITLE) {
                boolean updated = service.rename(entryId, user, text.strip());
                afterUpdate(updated, "Назву змінено.");
            } else {
                if (!body.isEmpty() && !text.isEmpty()
                        && !Character.isWhitespace(body.charAt(body.length() - 1))
                        && !Character.isWhitespace(text.charAt(0))) {
                    body.append(' ');
                }
                body.append(text);
                partCount++;
                updateBodyPrompt("");
            }
        }

        /** Зберігає непорожній опис або оновлює вибрані поля через сервіс. */
        void saveBody() {
            String value = body.toString();
            if (value.isBlank()) {
                hint("Опис порожній. Надішли текст і натисни «Зберегти».");
                return;
            }
            if (field == Field.NEW_CONTENT) {
                DiaryEntry saved = destination == null ? service.createEntry(user, title, value)
                        : service.createEntry(user, title, value, destination);
                cleanDraftMessages();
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
                detail(saved, 0, "");
            } else if (field == Field.CONTENT) {
                afterUpdate(service.changeContent(entryId, user, value), "Опис змінено.");
            } else if (field == Field.REPLACE) {
                afterUpdate(service.updateEntry(entryId, user, title, value), "Запис оновлено.");
            }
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
            field = null;
            body = null;
            title = null;
            actions = Map.of();
            lastButtons = List.of();
        }

        /** Після успішного оновлення показує нову картку й намагається зберегти попередню як знімок. */
        void afterUpdate(boolean updated, String notice) {
            finishInput();
            if (updated) {
                cleanDraftMessages();
                Integer previousCard = messageId;
                messageId = null;
                // Оновлення в БД уже виконано: збої другорядних дій не блокують нову картку.
                updatePreviousCard(previousCard);
                restoreKeyboard(notice);
                try {
                    service.findById(entryId, user).ifPresentOrElse(
                            entry -> detail(entry, 0, ""), this::missing);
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
                gateway.editButtons(chat, previousCard,
                        List.of(new MessageGateway.Button("⚙️ Дії", CallbackData.SNAPSHOT_ACTIONS)));
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Could not update the previous card after saving", e);
            }
        }

        /** Прив’язує одноразовий вибір до картки й зберігає її режим читання. */
        void confirmDelete(boolean full) {
            String readingText = lastText;
            int previous = messageId;
            show("Видалити “" + cardEntry.getTitle() + "”? Цю дію не можна скасувати.",
                    new Choice("Залишити запис", () -> {
                        if (full) {
                            int prompt = messageId;
                            messageId = gateway.card(chat, prompt, readingText, 0, cardEntry.getTitle().length(), fullButtons());
                            transferContinuations(prompt);
                        } else {
                            detail(cardEntry, offset, "");
                        }
                    }),
                    new Choice("Видалити назавжди", this::delete, true));
            transferContinuations(previous);
            deletePrompts.put(new ListMessage(chat, messageId), this);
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
