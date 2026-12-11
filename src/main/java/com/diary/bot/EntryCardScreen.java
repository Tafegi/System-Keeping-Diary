package com.diary.bot;

import com.diary.domain.DiaryEntry;
import com.diary.service.EntryService;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import static com.diary.bot.EntryMenu.HIDE;

/**
 * Показує сторінки та повний текст однієї картки, готує кнопки дій.
 * Після відмови від видалення відновлює перегляд цієї картки.
 */
final class EntryCardScreen {
    private static final DateTimeFormatter CARD_TIME = DateTimeFormatter.ofPattern("dd.MM.uuuu 'о' HH:mm");

    private final EntryMenu.Session session;
    private final ScreenRenderer renderer;
    private final boolean hasFolders;

    /** Підключає показ картки до її сесії та можливостей папок. */
    EntryCardScreen(EntryMenu.Session session, ScreenRenderer renderer, boolean hasFolders) {
        this.session = session;
        this.renderer = renderer;
        this.hasFolders = hasFolders;
    }

    /** Показує дії картки, не змінюючи текст запису. */
    void actionMenu() {
        actionButtons(false);
    }

    void actionButtons(boolean full) {
        // Leaving the field picker returns to stateless card buttons.
        session.releaseEditor();
        renderer.buttons(session.chat, session.messageId, actionRows(full));
    }

    List<MessageGateway.Button> actionRows(boolean full) {
        List<MessageGateway.Button> rows = new ArrayList<>();
        rows.add(link("✏️ Редагувати", session.offset, full ? CallbackAction.FULL_EDIT : CallbackAction.EDIT));
        if (hasFolders) {
            rows.add(link("📁 Перемістити", session.offset, full ? CallbackAction.FULL_MOVE : CallbackAction.MOVE, true));
            rows.add(link("До папки", session.offset, CallbackAction.FOLDER));
        }
        rows.add(new MessageGateway.Button("Сховати з чату", HIDE.data(), hasFolders));
        rows.add(link("🗑 Видалити запис", session.offset, full ? CallbackAction.FULL_DELETE : CallbackAction.DELETE));
        rows.add(link("Закрити дії", session.offset, full ? CallbackAction.EXPANDED_CLOSE : CallbackAction.VIEW));
        return rows;
    }

    /** Показує дату створення, дату зміни за наявності та одну частину довгого опису. */
    void detail(DiaryEntry entry, int offset, String notice) {
        session.entryId = entry.getId();
        String content = entry.getContent();
        session.cardEntry = entry;
        var page = CardText.pageAt(content, offset);
        session.offset = page.start();
        int end = page.end();
        String pageText = content.substring(session.offset, end);
        List<MessageGateway.Button> buttons = new ArrayList<>();
        if (page.total() > 1) {
            pageText += "\n\nСторінка " + page.number() + " з " + page.total();
            buttons.add(link("← Попередня", page.previous(), session.offset == 0 ? CallbackAction.EDGE_FIRST : CallbackAction.VIEW));
            buttons.add(link("Наступна →", end, end == content.length() ? CallbackAction.EDGE_LAST : CallbackAction.VIEW, true));
            buttons.add(link("📖 Показати весь запис", session.offset, CallbackAction.EXPAND));
        }
        buttons.add(link("⚙️ Дії", session.offset, CallbackAction.ACTIONS));
        Integer old = session.messageId;
        drawCard(notice, pageText, buttons);
        if (old != null) session.clearParts(old);
        session.finishInput();
        session.releaseEditor();
    }

    String heading(String notice) {
        DiaryEntry entry = session.cardEntry;
        String prefix = notice.isEmpty() ? "" : notice + "\n\n";
        String timestamps = "Створено: " + CARD_TIME.format(entry.getCreatedAt());
        if (entry.getUpdatedAt() != null) {
            timestamps += "\nОстання зміна: " + CARD_TIME.format(entry.getUpdatedAt().atZone(EntryService.DIARY_ZONE));
        }
        String folder = entry.getFolderId() == null ? "Без папки" : session.folderLabel(entry.getFolderId());
        return prefix + entry.getTitle() + "\n" + timestamps + "\n📁 Папка: " + folder + "\n\n";
    }

    void drawCard(String notice, String bodyText, List<MessageGateway.Button> buttons) {
        drawWithHeading(heading(notice), notice.isEmpty() ? 0 : notice.length() + 2, bodyText, buttons);
    }

    void drawWithHeading(String heading, int titleStart, String bodyText, List<MessageGateway.Button> buttons) {
        String text = heading + bodyText;
        session.messageId = renderer.card(session.chat, session.messageId, text, titleStart, session.cardEntry.getTitle().length(), buttons);
        session.lastText = text;
    }

    List<MessageGateway.Button> fullButtons() {
        return List.of(link("Згорнути запис", session.offset, CallbackAction.VIEW), link("⚙️ Дії", session.offset, CallbackAction.EXPANDED_ACTIONS));
    }

    void expand() {
        String content = session.cardEntry.getContent();
        String header = heading("");
        int firstEnd = CardText.chunkEnd(content, 0, CardText.MESSAGE_LIMIT - header.length());
        String continuationHeader = "Продовження запису\n\n";
        List<Integer> sent = new ArrayList<>();
        int original = session.messageId;
        try {
            for (int start = firstEnd; start < content.length();) {
                int end = CardText.chunkEnd(content, start, CardText.MESSAGE_LIMIT - continuationHeader.length());
                var button = end == content.length() ? new MessageGateway.Button("Згорнути запис", CallbackData.COLLAPSE) : HIDE;
                sent.add(renderer.menu(session.chat, null, continuationHeader + content.substring(start, end), List.of(button)));
                start = end;
            }
            drawWithHeading(header, 0, content.substring(0, firstEnd), fullButtons());
        } catch (RuntimeException error) {
            sent.forEach(id -> renderer.cleanup(session.chat, id));
            throw error;
        }
        session.clearParts(original);
        if (!sent.isEmpty()) {
            session.registerParts(sent);
        }
    }

    /** Створює кнопку картки з ідентифікатором запису, позицією та дією. */
    MessageGateway.Button link(String label, int position, CallbackAction action) {
        return link(label, position, action, false);
    }

    MessageGateway.Button link(String label, int position, CallbackAction action, boolean sameRow) {
        return new MessageGateway.Button(label, new CallbackData.Card(session.entryId, position, action).format(), sameRow);
    }

    /** Прив’язує одноразовий вибір до картки й зберігає її режим читання. */
    void confirmDelete(boolean full) {
        String readingText = session.lastText;
        int previous = session.messageId;
        session.show("Видалити “" + session.cardEntry.getTitle() + "”? Цю дію не можна скасувати.",
                new MenuChoice("Залишити запис", () -> {
                    if (full) {
                        int prompt = session.messageId;
                        session.messageId = renderer.card(session.chat, prompt, readingText, 0, session.cardEntry.getTitle().length(), fullButtons());
                        session.transferContinuations(prompt);
                    } else {
                        detail(session.cardEntry, session.offset, "");
                    }
                }),
                new MenuChoice("Видалити назавжди", session::delete, true));
        session.transferContinuations(previous);
        session.registerDeletePrompt();
    }
}
