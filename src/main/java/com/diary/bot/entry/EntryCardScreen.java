package com.diary.bot.entry;

import com.diary.bot.callback.CallbackAction;
import com.diary.bot.callback.CallbackData;
import com.diary.bot.ui.MessageGateway;
import com.diary.bot.ui.ScreenRenderer;
import com.diary.domain.DiaryEntry;
import com.diary.service.EntryService;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import static com.diary.bot.entry.EntryMenu.HIDE;

/**
 * Показує сторінки та повний текст однієї картки, готує кнопки дій.
 * Після відмови від видалення відновлює перегляд цієї картки.
 */
final class EntryCardScreen {
    private static final DateTimeFormatter CARD_TIME = DateTimeFormatter.ofPattern("dd.MM.uuuu 'о' HH:mm");

    private final EntryCardSession session;
    private final ScreenRenderer renderer;
    private final boolean hasFolders;

    /**
     * Підключає показ картки до її сесії та можливостей папок.
     *
     * @param session поточна сесія повідомлення або введення
     * @param renderer рендерер для надсилання, редагування й прибирання повідомлень
     * @param hasFolders чи доступні кнопки переходу й переміщення через меню папок
     */
    EntryCardScreen(EntryCardSession session, ScreenRenderer renderer, boolean hasFolders) {
        this.session = session;
        this.renderer = renderer;
        this.hasFolders = hasFolders;
    }

    /** Показує дії картки, не змінюючи текст запису. */
    void actionMenu() {
        actionButtons(false);
    }

    /**
     * Оновлює лише клавіатуру картки і знімає прив’язку активного редактора. Текст повідомлення та
     * продовження не перемальовуються.
     *
     * @param full чи зараз відкритий повний перегляд, а не одна сторінка опису
     */
    void actionButtons(boolean full) {
        // Leaving the field picker returns to stateless card buttons.
        session.releaseEditor();
        renderer.buttons(session.chat, session.messageId, actionRows(full));
    }

    /**
     * Формує кнопки для поточної позиції картки. Для повного перегляду використовує окремі callback-дії; якщо
     * папки не підключені, їхні дії не показує.
     *
     * @param full чи зараз відкритий повний перегляд, а не одна сторінка опису
     * @return кнопки дій із прапорцями групування в рядки
     */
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

    /**
     * Показує дату створення, дату зміни за наявності та одну частину довгого опису.
     *
     * @param entry запис власника, який потрібно показати
     * @param offset зміщення у тексті в одиницях UTF-16
     * @param notice додаткове повідомлення для користувача; порожній рядок означає, що його немає
     */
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

    /**
     * Формує заголовок картки з назвою, датою, розташуванням і необов’язковою службовою підказкою.
     *
     * @param notice додаткове повідомлення для користувача; порожній рядок означає, що його немає
     * @return готовий текст до початку опису картки
     */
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

    /**
     * Готує заголовок зі службовою підказкою та показує тіло картки, позначаючи назву жирним.
     *
     * @param notice додаткове повідомлення для користувача; порожній рядок означає, що його немає
     * @param bodyText частина опису, яку треба показати під заголовком
     * @param buttons inline-кнопки в порядку показу
     */
    void drawCard(String notice, String bodyText, List<MessageGateway.Button> buttons) {
        drawWithHeading(heading(notice), notice.isEmpty() ? 0 : notice.length() + 2, bodyText, buttons);
    }

    /**
     * Показує підготовлений заголовок і тіло. Запам’ятовує фактичний ID і текст показаної картки, щоб наявне
     * повідомлення можна було відновити.
     *
     * @param heading готовий заголовок картки, з можливими службовими рядками
     * @param titleStart початок жирної назви в повному тексті картки, в одиницях UTF-16
     * @param bodyText частина опису, яку треба показати під заголовком
     * @param buttons inline-кнопки в порядку показу
     */
    void drawWithHeading(String heading, int titleStart, String bodyText, List<MessageGateway.Button> buttons) {
        String text = heading + bodyText;
        session.messageId = renderer.card(session.chat, session.messageId, text, titleStart, session.cardEntry.getTitle().length(), buttons);
        session.lastText = text;
    }

    /**
     * Готує дві кнопки повного перегляду для поточної позиції читання.
     *
     * @return кнопки згортання та відкриття дій повного перегляду
     */
    List<MessageGateway.Button> fullButtons() {
        return List.of(link("Згорнути запис", session.offset, CallbackAction.VIEW), link("⚙️ Дії", session.offset, CallbackAction.EXPANDED_ACTIONS));
    }

    /**
     * Показує повний опис частинами за лімітом Telegram. Реєструє продовження тільки після успішного показу;
     * при помилці прибирає частини, які вже встиг надіслати.
     */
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

    /**
     * Створює кнопку картки з ідентифікатором запису, позицією та дією.
     *
     * @param label підпис, який бачить користувач
     * @param position зміщення в описі, яке потрапить у callback-дані
     * @param action дія картки, яку потрібно закодувати в кнопці
     * @return кнопка із підписом, протокольними даними й місцем у рядку
     */
    MessageGateway.Button link(String label, int position, CallbackAction action) {
        return link(label, position, action, false);
    }

    /**
     * Створює кнопку із закодованими ID запису, позицією та дією. Дає змогу відновити потрібну картку за
     * натисканням.
     *
     * @param label підпис, який бачить користувач
     * @param position зміщення в описі, яке потрапить у callback-дані
     * @param action дія картки, яку потрібно закодувати в кнопці
     * @param sameRow чи розмістити кнопку в рядку з попередньою
     * @return кнопка із підписом, протокольними даними й місцем у рядку
     */
    MessageGateway.Button link(String label, int position, CallbackAction action, boolean sameRow) {
        return new MessageGateway.Button(label, new CallbackData.Card(session.entryId, position, action).format(), sameRow);
    }

    /**
     * Прив’язує одноразовий вибір до картки й зберігає її режим читання.
     * <p>
     * Кнопка підтвердження лише реєструє дію видалення; натискання «Залишити запис» відновлює режим, з якого
     * користувач зайшов у діалог. У повному перегляді вже надіслані продовження використовуються повторно.
     *
     * @param full чи зараз відкритий повний перегляд, а не одна сторінка опису
     */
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
