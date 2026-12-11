package com.diary.bot.entry;

import com.diary.bot.callback.CallbackData;
import com.diary.bot.routing.CommandRouter;
import com.diary.bot.routing.IncomingMessage;
import com.diary.bot.ui.ChatUi;
import com.diary.bot.ui.MessageGateway;
import com.diary.bot.ui.ScreenRenderer;
import com.diary.domain.DiaryEntry;
import com.diary.service.EntryService;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Веде дані одного активного введення: назву, частини опису та місце збереження.
 * Обробляє підтвердження виходу; після помилки збереження текст лишається для повтору.
 */
final class DraftFlow {
    /** Поточний крок введення: створення або зміна наявного запису. */
    private enum Field { NEW_TITLE, NEW_CONTENT, TITLE, CONTENT, REPLACE }

    /** Дії меню, потрібні після введення; стан решти екранів сюди не передається. */
    interface View {
        /**
         * Показує підказку на поточному екрані, залишаючи введення активним.
         *
         * @param text пояснення чи помилка, яку бачить користувач
         */
        void hint(String text);

        /** Додає скасування до картки на час редагування. */
        void showDraftCancel();

        /** Повертає попередній екран після скасування. */
        void returnAfterCancel();

        /**
         * Показує новий запис і за потреби оновлює його папку.
         *
         * @param saved збережений запис з ідентифікатором із бази
         * @param destination ідентифікатор папки призначення або {@code null} для запису без папки
         */
        void created(DiaryEntry saved, Long destination);

        /**
         * Показує результат оновлення наявного запису.
         *
         * @param updated чи знайшов і оновив сервіс запис власника
         * @param notice додаткове повідомлення для користувача; порожній рядок означає, що його немає
         */
        void afterUpdate(boolean updated, String notice);
    }

    private static final Logger LOG = Logger.getLogger(DraftFlow.class.getName());

    private final long user;
    private final long chat;
    private final View view;
    private final EntryService service;
    private final ChatUi ui;
    private final ScreenRenderer renderer;
    private Long destination;
    private String destinationLabel;
    private String title;
    private StringBuilder body;
    private Field field;
    private Integer keyboardPrompt;
    private int partCount;
    private long entryId;
    private Integer titlePrompt;
    private Integer prompt;
    private Integer confirmation;
    private Runnable pending;
    private final List<Integer> inputs = new ArrayList<>();

    /**
     * Створює сценарій введення для конкретного власника й чату.
     *
     * @param user ідентифікатор власника даних
     * @param chat ідентифікатор чату Telegram
     * @param service сервіс операцій із записами
     * @param ui контролер нижньої клавіатури й тимчасових повідомлень
     * @param renderer рендерер для надсилання, редагування й прибирання повідомлень
     * @param view операції показу й переходів, які надає меню
     */
    DraftFlow(long user, long chat, EntryService service, ChatUi ui, ScreenRenderer renderer, View view) {
        this.user = user;
        this.chat = chat;
        this.view = view;
        this.service = service;
        this.ui = ui;
        this.renderer = renderer;
    }

    /**
     * Запам’ятовує папку нового запису та її підпис для підказки.
     *
     * @param folder ідентифікатор папки або {@code null} для запису без папки
     * @param label підпис розташування, який буде видно в підказці
     */
    void destination(Long folder, String label) {
        destination = folder;
        destinationLabel = label;
    }

    /** Показує запит назви нового запису й очікує на відповідь. */
    void askTitle() {
        titlePrompt = ui.askTitle(chat, destinationLabel);
        field = Field.NEW_TITLE;
    }

    /**
     * Повертає, чи сценарій зараз приймає повідомлення користувача.
     *
     * @return {@code true}, якщо встановлено поточний крок введення
     */
    boolean active() { return field != null; }

    /**
     * Зіставляє кнопку з підказкою активного введення опису.
     *
     * @param source ідентифікатор повідомлення, яке ініціювало дію
     * @return {@code true}, якщо кнопка належить підказці активного опису
     */
    boolean ownsPrompt(int source) { return body != null && Integer.valueOf(source).equals(prompt); }

    /**
     * Зіставляє кнопку з активним підтвердженням виходу.
     *
     * @param source ідентифікатор повідомлення, яке ініціювало дію
     * @return {@code true}, якщо повідомлення є поточним підтвердженням виходу
     */
    boolean ownsConfirmation(int source) { return Integer.valueOf(source).equals(confirmation); }

    /**
     * Продовжує введення або скасовує його й виконує відкладений перехід.
     *
     * @param discard чи відкинути чернетку й виконати відкладений перехід
     */
    void decideExit(boolean discard) {
        Runnable action = pending;
        clearConfirmation();
        if (discard) {
            cancel();
            if (action != null) action.run();
        }
    }

    /**
     * Починає перейменування вже відкритого запису.
     *
     * @param id ідентифікатор запису
     */
    void editTitle(long id) {
        entryId = id;
        field = Field.TITLE;
    }

    /**
     * Починає опис нового запису з назвою та необов’язковою першою частиною.
     *
     * @param name назва нового запису, передана командою чи введена повідомленням
     * @param initial перша частина опису або порожній рядок
     * @throws IllegalArgumentException якщо назва не відповідає обмеженням запису
     */
    void startBody(String name, String initial) {
        beginBody(Field.NEW_CONTENT, 0, null, name, initial);
    }

    /**
     * Починає заміну лише опису, використовуючи назву запису для підказки.
     *
     * @param id ідентифікатор запису
     * @param currentTitle наявний заголовок запису, якщо новий заголовок не введено
     */
    void editBody(long id, String currentTitle) {
        beginBody(Field.CONTENT, id, currentTitle, null, "");
    }

    /**
     * Готує заміну назви й опису наявного запису.
     *
     * @param id ідентифікатор запису
     * @param currentTitle наявний заголовок запису, якщо новий заголовок не введено
     * @param name нова назва запису
     * @param initial перша частина опису або порожній рядок
     * @throws IllegalArgumentException якщо нова назва не відповідає обмеженням
     */
    void replace(long id, String currentTitle, String name, String initial) {
        beginBody(Field.REPLACE, id, currentTitle, name, initial);
    }

    /**
     * Скидає крок, текст і ціль введення без прибирання повідомлень.
     * <p>
     * Не видаляє вже надіслані підказки й повідомлення: прибирання виконується окремими методами, коли
     * сценарій справді завершено.
     */
    void resetInput() {
        field = null;
        body = null;
        title = null;
        entryId = 0;
    }

    /**
     * Оновлює підказку чернетки; повертає false, якщо підказку має показати картка.
     *
     * @param text текст, з яким працює операція
     * @return {@code true}, якщо оновлено підказку чернетки, інакше {@code false}
     */
    boolean showHint(String text) {
        if (field != Field.NEW_TITLE && prompt != null) {
            updateBodyPrompt(text);
            return true;
        }
        if (field == Field.NEW_TITLE) {
            Integer previous = titlePrompt;
            titlePrompt = renderer.keyboard(chat, text, ChatUi.SAVE, ChatUi.CANCEL);
            renderer.cleanup(chat, previous);
            return true;
        }
        return false;
    }

    /**
     * Запам’ятовує повідомлення чернетки для прибирання після завершення.
     *
     * @param message вхідне повідомлення з даними відправника й чату
     */
    void remember(IncomingMessage message) {
        if (message.messageId() != null) inputs.add(message.messageId());
    }

    /**
     * Додає підтвердження й відкладає перехід до рішення користувача.
     *
     * @param action відкладений перехід або {@code null}, якщо треба лише скасувати чернетку
     */
    void confirmExit(Runnable action) {
        pending = action;
        if (confirmation != null) return;
        confirmation = renderer.menu(chat, null, "Відкинути незбережені зміни?",
                List.of(new MessageGateway.Button("Продовжити запис", CallbackData.CONTINUE),
                        new MessageGateway.Button("Відкинути чернетку", CallbackData.DISCARD, true)));
    }

    /** Прибирає підтвердження та скидає відкладений перехід. */
    private void clearConfirmation() {
        renderer.cleanup(chat, confirmation);
        confirmation = null;
        pending = null;
    }

    /** Прибирає введені повідомлення й підказки поточної чернетки. */
    void cleanDraftMessages() {
        inputs.forEach(id -> renderer.cleanup(chat, id));
        inputs.clear();
        renderer.cleanup(chat, titlePrompt);
        titlePrompt = null;
        clearPrompts();
    }

    /** Прибирає підказки опису та запит підтвердження. */
    void clearPrompts() {
        renderer.cleanup(chat, keyboardPrompt);
        keyboardPrompt = null;
        renderer.cleanup(chat, prompt);
        prompt = null;
        clearConfirmation();
    }

    /** Обидві кнопки скасування проходять однакову перевірку незбереженого введення. */
    void requestCancel() {
        if (title != null || (body != null && !body.isEmpty())) confirmExit(null);
        else cancel();
    }

    /** Прибирає незбережене введення й повертає головну клавіатуру. */
    private void cancel() {
        cleanDraftMessages();
        view.returnAfterCancel();
        ui.home(chat);
    }

    /**
     * Перевіряє назву та починає збирати частини опису з явним збереженням.
     *
     * @param mode крок створення або режим редагування опису
     * @param id ідентифікатор запису для редагування або 0 для нового
     * @param currentTitle наявний заголовок запису, якщо новий заголовок не введено
     * @param newTitle нова назва або {@code null}, якщо поточну назву не змінюють
     * @param initial перша частина опису або порожній рядок
     * @throws IllegalArgumentException якщо передана назва порожня, багаторядкова або задовга
     */
    private void beginBody(Field mode, long id, String currentTitle, String newTitle, String initial) {
        if (newTitle != null && (newTitle.isBlank() || newTitle.lines().count() != 1
                || newTitle.length() > DiaryEntry.MAX_TITLE_LENGTH)) {
            throw new IllegalArgumentException("Введи назву одним рядком до "
                    + DiaryEntry.MAX_TITLE_LENGTH + " символів.");
        }
        if (id != 0) view.showDraftCancel();
        if (titlePrompt == null) {
            String caption = newTitle != null ? newTitle : currentTitle;
            keyboardPrompt = ui.draftKeyboard(chat, caption);
        }
        renderer.cleanup(chat, prompt);
        prompt = null;
        entryId = id;
        field = mode;
        title = newTitle;
        body = new StringBuilder(initial);
        partCount = initial.isEmpty() ? 0 : 1;
        updateBodyPrompt("");
    }

    /**
     * Показує кількість отриманих частин, підказку та дії чернетки.
     *
     * @param hint рядок додаткової підказки; порожній рядок її не додає
     */
    private void updateBodyPrompt(String hint) {
        String text = "Надішли текст одним або кількома повідомленнями. Коли закінчиш, натисни «Зберегти».";
        if (destinationLabel != null) text += "\nМісце збереження: " + destinationLabel;
        text += "\nОтримано частин: " + partCount;
        if (!hint.isEmpty()) text += "\n" + hint;
        var buttons = List.of(new MessageGateway.Button(ChatUi.SAVE, CallbackData.DRAFT_SAVE),
                new MessageGateway.Button(ChatUi.CANCEL, CallbackData.DRAFT_CANCEL));
        prompt = renderer.menu(chat, prompt, text, buttons);
    }

    /**
     * Обробляє нижню клавіатуру або додає введення до активної чернетки.
     * Помилка повертається як підказка й не закриває сценарій.
     * <p>
     * Текст нижньої кнопки скасування проходить тим самим сценарієм, що й кнопка під підказкою. Інший текст
     * спочатку знімає відкладене підтвердження; звичайні повідомлення зберігаються в порядку надходження.
     *
     * @param message вхідне повідомлення з даними відправника й чату
     */
    void handleText(IncomingMessage message) {
        try {
            String text = message.text();
            if (ChatUi.CANCEL.equals(text)) {
                renderer.cleanup(chat, message.messageId());
                requestCancel();
                return;
            }
            clearConfirmation();
            if (ChatUi.SAVE.equals(text) && (field == Field.NEW_TITLE || body != null)) {
                renderer.cleanup(chat, message.messageId());
                if (field == Field.NEW_TITLE) view.hint("Спочатку введи назву запису.");
                else saveBody();
                return;
            }
            remember(message);
            accept(text);
        } catch (IllegalArgumentException error) {
            view.hint(error.getMessage());
        } catch (RuntimeException error) {
            LOG.log(Level.WARNING, "Entry input failed", error);
            view.hint(CommandRouter.GENERIC_ERROR_MESSAGE);
        }
    }

    /** Зберігає опис після натискання кнопки під підказкою. */
    void saveFromPrompt() {
        clearConfirmation();
        saveBody();
    }

    /**
     * Обробляє назву або додає частину опису, не втрачаючи внутрішні переноси.
     *
     * @param text назва або нова частина опису без змін внутрішніх переносів
     */
    private void accept(String text) {
        if (field == Field.NEW_TITLE) {
            startBody(text.strip(), "");
        } else if (field == Field.TITLE) {
            boolean updated = service.rename(entryId, user, text.strip());
            view.afterUpdate(updated, "Назву змінено.");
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

    /**
     * Зберігає непорожній опис або оновлює вибрані поля через сервіс.
     * <p>
     * Для нового запису видаляє тимчасові повідомлення лише після успішного запису в БД. Під час редагування
     * повідомляє меню, яке відновлює потрібний екран. Порожній опис залишає чернетку активною.
     */
    private void saveBody() {
        String value = body.toString();
        if (value.isBlank()) {
            view.hint("Опис порожній. Надішли текст і натисни «Зберегти».");
            return;
        }
        if (field == Field.NEW_CONTENT) {
            DiaryEntry saved = destination == null ? service.createEntry(user, title, value)
                    : service.createEntry(user, title, value, destination);
            cleanDraftMessages();
            view.created(saved, destination);
        } else if (field == Field.CONTENT) {
            view.afterUpdate(service.changeContent(entryId, user, value), "Опис змінено.");
        } else if (field == Field.REPLACE) {
            view.afterUpdate(service.updateEntry(entryId, user, title, value), "Запис оновлено.");
        }
    }

}
