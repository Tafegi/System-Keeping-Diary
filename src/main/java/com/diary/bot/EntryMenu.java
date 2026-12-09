package com.diary.bot;

import com.diary.bot.command.BotCommand;
import com.diary.domain.DiaryEntry;
import com.diary.service.EntryService;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
public final class EntryMenu implements BotCommand {

    public static final String NAME = "/entries";
    public static final String BUTTON_TEXT = "Записи";

    private static final DateTimeFormatter CARD_TIME = DateTimeFormatter.ofPattern("dd.MM.uuuu 'о' HH:mm");
    private static final int PAGE_SIZE = 5;
    private static final DateTimeFormatter BUTTON_DATE_FORMAT = DateTimeFormatter.ofPattern("dd.MM.uuuu");
    private static final Logger LOG = Logger.getLogger(EntryMenu.class.getName());

    private final Map<Long, Integer> lastEntriesButtonMessages = new HashMap<>();
    private final ChatUi ui;
    private final EntryService service;
    private final MessageGateway gateway;
    private static final MessageGateway.Button HIDE = new MessageGateway.Button("Прибрати", "hide");
    private record ListMessage(long chat, int id) {}
    private final Map<ListMessage, Session> lists = new HashMap<>();
    private final Map<Long, Session> sessions = new HashMap<>(); // список або створення
    private final Map<Long, Session> editors = new HashMap<>();  // активні кнопки однієї картки

    /** Створює меню з окремим контролером нижньої клавіатури. */
    public EntryMenu(EntryService service, MessageGateway gateway) {
        this(service, gateway, new ChatUi(gateway));
    }

    /** Створює меню зі спільним для команд контролером клавіатури. */
    public EntryMenu(EntryService service, MessageGateway gateway, ChatUi ui) {
        this.ui = ui;
        this.service = service;
        this.gateway = gateway;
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
        Session browser = sessionFor(message);
        if (BUTTON_TEXT.equals(message.text())) browser.entriesRequestId = message.messageId();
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
        Session session = sessionFor(message);
        ui.clearHome(message.chatId());
        session.remember(message);
        if (title == null) {
            session.titlePrompt = ui.askTitle(session.chat);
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
        Session browser = sessions.get(user);
        Session editor = editors.get(user);
        Session list = lists.get(new ListMessage(chat, source));
        if (list != null && list.user != user) return null;
        Session input = activeInput(user);
        if (input != null && input.confirmation != null && input.confirmation == source && input.chat == chat) {
            Runnable action = input.pending;
            input.clearConfirmation();
            if ("discard".equals(data)) {
                input.cancel();
                action.run();
            }
            return null;
        }
        if ("snapshot:actions".equals(data)) {
            gateway.editButtons(chat, source, List.of(HIDE));
            return null;
        }
        if (data.startsWith("draft:")) {
            if (input == null || input.chat != chat || input.body == null
                    || !Integer.valueOf(source).equals(input.prompt)) return null;
            input.clearConfirmation();
            if ("draft:save".equals(data)) input.saveBody();
            if ("draft:cancel".equals(data)) input.cancel();
            return null;
        }
        if (HIDE.data().equals(data)) {
            if (matches(input, chat, source)) input.cancel();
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
            if (data.startsWith("card:") && (data.endsWith(":actions") || data.endsWith(":edit"))) {
                active.confirmExit(() -> press(user, chat, source, visibleText, data));
            }
            return "Спочатку заверши або скасуй поточне введення.";
        }
        if (data.startsWith("card:")) {
            if (matches(editor, chat, source)) return null;
            String[] parts = data.split(":", -1);
            if (parts.length != 4) return null;
            long id = Long.parseLong(parts[1]);
            int offset = Integer.parseInt(parts[2]);
            if (id <= 0 || offset < 0) return null;
            var result = service.findById(id, user);
            if (result.isEmpty()) return "Запис уже недоступний.";
            // Звичайна картка відновлюється за кнопкою навіть після перезапуску.
            Session card = new Session(user, chat);
            card.messageId = source;
            card.entryId = id;
            card.offset = offset;
            card.lastText = visibleText;
            if (editor != null && !matches(editor, chat, source)) {
                // Не залишаємо застаріле меню вибору поля в попередній картці.
                editor.open(editor.entryId);
            }
            switch (parts[3]) {
                case "view" -> card.detail(result.get(), offset, "");
                case "actions" -> card.actionMenu();
                case "edit" -> card.edit();
                case "delete" -> card.confirmDelete();
                case "list" -> card.backToList("");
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
        Session session = editors.get(message.userId());
        if (session == null || session.field == null) session = sessions.get(message.userId());

        if (session == null || session.chat != message.chatId()) {
            return false;
        }

        if (session.field == null) return false;
        try {
            if (session.confirmation != null) session.clearConfirmation();
            if (ChatUi.CANCEL.equals(message.text())) {
                ui.remove(session.chat, message.messageId());
                session.cancel();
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
    private record Choice(String label, Runnable action) {}

    /** Формує підпис з датою, крім списку «За сьогодні», де дата однакова. */
    private static String entryButtonLabel(DiaryEntry entry, int period) {
        if (period == 1) {
            return entry.getTitle();
        }

        return entry.getTitle() + " · " + entry.getDate().format(BUTTON_DATE_FORMAT);
    }

    /** Виконує перехід або запитує підтвердження, якщо є незбережене введення. */
    void navigate(IncomingMessage message, Runnable action) {
        if (BUTTON_TEXT.equals(message.text()) && message.messageId() != null) {
            Integer previous = lastEntriesButtonMessages.put(message.chatId(), message.messageId());
            if (!message.messageId().equals(previous)) ui.remove(message.chatId(), previous);
        }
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
            clearConfirmation();
            confirmation = gateway.sendMenu(chat, "Відкинути незбережені зміни?",
                    List.of(new MessageGateway.Button("Продовжити введення", "continue"),
                            new MessageGateway.Button("Відкинути чернетку", "discard")));
            pending = action;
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

        /** Відкидає чернетку без запису в БД і відновлює нижню клавіатуру. */
        void cancel() {
            if (entryId == 0) {
                cleanDraftMessages();
                hide();
            } else {
                clearPrompts();
                open(entryId);
            }
            ui.home(chat);
        }

        /** Показує дії картки, не змінюючи текст запису. */
        void actionMenu() {
            controls(new Choice("Редагувати", this::edit), new Choice("Видалити", this::confirmDelete),
                    new Choice("Прибрати", this::hide),
                    new Choice("До списку", () -> { open(entryId); backToList(""); }),
                    new Choice("Назад", () -> open(entryId)));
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
                String key = UUID.randomUUID().toString();
                next.put(key, choice.action());
                buttons.add(new MessageGateway.Button(choice.label(), key));
            }

            if (periodList) buttons.add(HIDE);
            else if (!buttonsOnly) {
                String close = UUID.randomUUID().toString();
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
                Integer previous = prompt;
                prompt = gateway.sendKeyboard(chat, text, ChatUi.CANCEL);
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
            String text = heading + (entries.isEmpty() ? "\nЗа цей період записів немає." : " · сторінка " + (number + 1));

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
            offset = Math.min(offset, content.length());
            if (offset == content.length() || (offset > 0 && Character.isLowSurrogate(content.charAt(offset)))) {
                offset = 0;
            }
            this.offset = offset;
            int end = offset;
            for (int n = 0; n < 1800 && end < content.length(); n++) {
                end += Character.charCount(content.codePointAt(end));
            }
            List<MessageGateway.Button> buttons = new ArrayList<>();
            if (offset > 0) buttons.add(link("← Початок опису", 0, "view"));
            if (end < content.length()) buttons.add(link("Продовження опису →", end, "view"));
            buttons.add(link("Дії", offset, "actions"));
            String prefix = notice.isEmpty() ? "" : notice + "\n\n";
            String timestamps = "Створено: " + CARD_TIME.format(entry.getCreatedAt());
            if (entry.getUpdatedAt() != null) {
                timestamps += "\nОстання зміна: " + CARD_TIME.format(entry.getUpdatedAt().atZone(EntryService.DIARY_ZONE));
            }
            display(prefix + entry.getTitle() + "\n" + timestamps + "\n\n"
                    + content.substring(offset, end), buttons);
            finishInput();
            editors.remove(user, this);
        }

        /** Створює кнопку картки з ідентифікатором запису, позицією та дією. */
        MessageGateway.Button link(String label, int position, String action) {
            return new MessageGateway.Button(label, "card:" + entryId + ":" + position + ":" + action);
        }

        /** Прибирає повідомлення екрана і пов’язаний стан, не видаляючи запис. */
        void hide() {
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
            if (entryId == 0) {
                Integer previousHint = prompt;
                keyboardPrompt = ui.askBody(chat);
                ui.remove(chat, previousHint);
                prompt = null;
            } else {
                controls(new Choice(ChatUi.CANCEL, this::cancel));
                keyboardPrompt = ui.askBody(chat);
            }
            field = mode;
            title = newTitle;
            body = new StringBuilder(initial);
            partCount = initial.isEmpty() ? 0 : 1;
            updateBodyPrompt("");
        }

        /** Показує кількість отриманих частин, підказку та дії чернетки. */
        void updateBodyPrompt(String hint) {
            String text = "Надішли текст одним або кількома повідомленнями. Коли закінчиш, натисни «Зберегти».";
            if (partCount > 0) text += "\nОтримано частин: " + partCount;
            if (!hint.isEmpty()) text += "\n" + hint;
            var buttons = List.of(new MessageGateway.Button(ChatUi.SAVE, "draft:save"),
                    new MessageGateway.Button(ChatUi.CANCEL, "draft:cancel"));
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
                DiaryEntry saved = service.createEntry(user, title, value);
                cleanDraftMessages();
                finishInput();
                sessions.remove(user, this);
                detail(saved, 0, "Запис збережено.");
                ui.home(chat);
            } else if (field == Field.CONTENT) {
                afterUpdate(service.changeContent(entryId, user, value), "Опис змінено.");
            } else if (field == Field.REPLACE) {
                afterUpdate(service.updateEntry(entryId, user, title, value), "Запис оновлено.");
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
                try {
                    ui.home(chat);
                } catch (RuntimeException e) {
                    LOG.log(Level.WARNING, "Could not restore the main keyboard after update", e);
                }
                try {
                    service.findById(entryId, user).ifPresentOrElse(
                            entry -> detail(entry, 0, notice), this::missing);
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
                        List.of(new MessageGateway.Button("Дії", "snapshot:actions")));
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Could not update the previous card after saving", e);
            }
        }

        /** Запитує підтвердження перед видаленням запису. */
        void confirmDelete() {
            controls(
                    new Choice("Так, видалити", this::delete),
                    new Choice("Скасувати", () -> open(entryId)));
        }

        /** Видаляє запис власника й показує результат. */
        void delete() {
            boolean deleted = service.deleteEntry(entryId, user);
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
