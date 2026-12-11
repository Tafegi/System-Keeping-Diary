package com.diary.bot;

import com.diary.domain.DiaryEntry;
import com.diary.service.EntryService;
import java.util.ArrayList;
import java.util.List;

/**
 * Веде дані одного активного введення: назву, частини опису та місце збереження.
 * Обробляє підтвердження виходу; після помилки збереження текст лишається для повтору.
 */
final class DraftFlow {
    enum Field { NEW_TITLE, NEW_CONTENT, TITLE, CONTENT, REPLACE }

    private final EntryMenu.Session session;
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
    private Integer titlePrompt;
    private Integer prompt;
    private Integer confirmation;
    private Runnable pending;
    private final List<Integer> inputs = new ArrayList<>();


    DraftFlow(EntryMenu.Session session, EntryService service, ChatUi ui, ScreenRenderer renderer) {
        this.session = session;
        this.service = service;
        this.ui = ui;
        this.renderer = renderer;
    }

    void destination(Long folder, String label) {
        destination = folder;
        destinationLabel = label;
    }

    void askTitle() {
        titlePrompt = ui.askTitle(session.chat, destinationLabel);
        field = Field.NEW_TITLE;
    }

    boolean active() { return field != null; }
    boolean awaitingTitle() { return field == Field.NEW_TITLE; }
    boolean collectingBody() { return body != null; }
    boolean ownsPrompt(int source) { return collectingBody() && Integer.valueOf(source).equals(prompt); }
    boolean ownsConfirmation(int source) { return Integer.valueOf(source).equals(confirmation); }

    void decideExit(boolean discard) {
        Runnable action = pending;
        clearConfirmation();
        if (discard) {
            cancel();
            if (action != null) action.run();
        }
    }

    void editTitle() { field = Field.TITLE; }

    void resetInput() {
        field = null;
        body = null;
        title = null;
    }

    boolean showHint(String text) {
        if (field != Field.NEW_TITLE && prompt != null) {
            updateBodyPrompt(text);
            return true;
        }
        if (field == Field.NEW_TITLE) {
            Integer previous = titlePrompt;
            titlePrompt = renderer.keyboard(session.chat, text, ChatUi.SAVE, ChatUi.CANCEL);
            renderer.cleanup(session.chat, previous);
            return true;
        }
        return false;
    }

    /** Запам’ятовує повідомлення чернетки для прибирання після завершення. */
    void remember(IncomingMessage message) {
        if (message.messageId() != null) inputs.add(message.messageId());
    }

    /** Додає підтвердження й відкладає перехід до рішення користувача. */
    void confirmExit(Runnable action) {
        pending = action;
        if (confirmation != null) return;
        confirmation = renderer.menu(session.chat, null, "Відкинути незбережені зміни?",
                List.of(new MessageGateway.Button("Продовжити запис", CallbackData.CONTINUE),
                        new MessageGateway.Button("Відкинути чернетку", CallbackData.DISCARD, true)));
    }

    /** Прибирає підтвердження та скидає відкладений перехід. */
    void clearConfirmation() {
        renderer.cleanup(session.chat, confirmation);
        confirmation = null;
        pending = null;
    }

    /** Прибирає введені повідомлення й підказки поточної чернетки. */
    void cleanDraftMessages() {
        inputs.forEach(id -> renderer.cleanup(session.chat, id));
        inputs.clear();
        renderer.cleanup(session.chat, titlePrompt);
        titlePrompt = null;
        clearPrompts();
    }

    /** Прибирає підказки опису та запит підтвердження. */
    void clearPrompts() {
        renderer.cleanup(session.chat, keyboardPrompt);
        keyboardPrompt = null;
        renderer.cleanup(session.chat, prompt);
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
        session.returnAfterCancel();
        ui.home(session.chat);
    }

    /** Перевіряє назву та починає збирати частини опису з явним збереженням. */
    void beginBody(Field mode, String newTitle, String initial) {
        if (newTitle != null && (newTitle.isBlank() || newTitle.lines().count() != 1
                || newTitle.length() > DiaryEntry.MAX_TITLE_LENGTH)) {
            throw new IllegalArgumentException("Введи назву одним рядком до "
                    + DiaryEntry.MAX_TITLE_LENGTH + " символів.");
        }
        if (session.entryId != 0) session.showDraftCancel();
        if (titlePrompt == null) {
            String caption = newTitle != null ? newTitle : session.cardEntry.getTitle();
            keyboardPrompt = ui.draftKeyboard(session.chat, caption);
        }
        renderer.cleanup(session.chat, prompt);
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
        prompt = renderer.menu(session.chat, prompt, text, buttons);
    }

    /** Обробляє назву або додає частину опису, не втрачаючи внутрішні переноси. */
    void accept(String text) {
        if (field == Field.NEW_TITLE) {
            beginBody(Field.NEW_CONTENT, text.strip(), "");
        } else if (field == Field.TITLE) {
            boolean updated = service.rename(session.entryId, session.user, text.strip());
            session.afterUpdate(updated, "Назву змінено.");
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
            session.hint("Опис порожній. Надішли текст і натисни «Зберегти».");
            return;
        }
        if (field == Field.NEW_CONTENT) {
            DiaryEntry saved = destination == null ? service.createEntry(session.user, title, value)
                    : service.createEntry(session.user, title, value, destination);
            cleanDraftMessages();
            session.created(saved, destination);
        } else if (field == Field.CONTENT) {
            session.afterUpdate(service.changeContent(session.entryId, session.user, value), "Опис змінено.");
        } else if (field == Field.REPLACE) {
            session.afterUpdate(service.updateEntry(session.entryId, session.user, title, value), "Запис оновлено.");
        }
    }

}
