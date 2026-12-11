package com.diary.bot.entry;

import com.diary.bot.folder.FolderMenu;
import com.diary.bot.routing.CommandRouter;
import com.diary.bot.routing.IncomingMessage;
import com.diary.bot.ui.ChatUi;
import com.diary.bot.ui.MessageGateway;
import com.diary.repository.DatabaseConnection;
import com.diary.repository.JdbcEntryRepository;
import com.diary.repository.JdbcFolderRepository;
import com.diary.domain.Folder.Listing;
import com.diary.service.FolderService;
import com.diary.service.EntryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Інтеграційні сценарії папок, чернеток і карток на справжньому JDBC-репозиторії з H2 та тестовим
 * Telegram-шлюзом.
 */
class FolderWorkflowTest {
    private final OpenedCardsTest.Chat chat = new OpenedCardsTest.Chat();
    private final DatabaseConnection db = new DatabaseConnection("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
    private final FolderService folders = new FolderService(new JdbcFolderRepository(db));
    private final EntryService entries = new EntryService(new JdbcEntryRepository(db), Clock.system(EntryService.DIARY_ZONE));
    private final EntryMenu menu = new EntryMenu(entries, chat, new ChatUi(chat), folders);
    private static final long USER = 9;

    /**
     * Двічі застосовує спільний SQL-скрипт у тестовій H2. Перевіряє також, що схему можна застосувати
     * повторно перед інтеграційними сценаріями.
     *
     * @throws Exception якщо ресурс зі схемою або JDBC-з’єднання недоступні
     */
    @BeforeEach void schema() throws Exception {
        try (var resource = getClass().getResourceAsStream("/schema.sql");
             var connection = db.getConnection(); var statement = connection.createStatement()) {
            String sql = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
            statement.execute(sql);
            statement.execute(sql);
        }
    }

    /**
     * Проходить створення, переміщення та скасування окремими екранами. Перевіряє, що прибирання картки
     * не підміняє незалежні повідомлення.
     */
    @Test void creationMoveCancellationAndHideUseIndependentMessages() {
        menu.folders().execute(new IncomingMessage(USER, USER, FolderMenu.BUTTON));
        int list = chat.sequence;
        click(list, "＋ Створити папку");
        input("Навчання");
        click(list, "＋ Створити підпапку");
        input("Практичні");
        click(list, "＋ Додати запис сюди");
        assertTrue(chat.screens.get(chat.sequence).text().contains("Навчання › Практичні"));
        int titlePrompt = chat.sequence;
        assertEquals(List.of(ChatUi.SAVE, ChatUi.CANCEL), chat.keyboards.get(titlePrompt));
        input("Звіт");
        int bodyPrompt = chat.sequence;
        assertEquals(titlePrompt + 1, bodyPrompt);
        assertEquals(List.of(ChatUi.SAVE, ChatUi.CANCEL), labels(bodyPrompt));
        assertTrue(chat.screens.get(bodyPrompt).text().contains("Отримано частин: 0"));
        input("Частина 1");
        input("Частина 2");
        assertEquals(bodyPrompt, chat.sequence);
        assertTrue(chat.screens.get(bodyPrompt).text().contains("Отримано частин: 2"));
        click(bodyPrompt, "Зберегти");
        assertFalse(chat.screens.containsKey(bodyPrompt));
        assertFalse(chat.screens.containsKey(titlePrompt));
        var entry = entries.findAllByUserId(USER).getFirst();
        assertEquals("Частина 1 Частина 2", entry.getContent());
        int card = chat.sequence;
        assertTrue(chat.screens.get(card).text().startsWith("Звіт\n"));
        assertTrue(chat.screens.get(card).text().contains("Навчання › Практичні"));
        click(card, "⚙️ Дії");
        click(card, "📁 Перемістити");
        int picker = chat.sequence;
        click(picker, FolderMenu.UNFILED);
        click(picker, "Скасувати");
        assertEquals(entry.getFolderId(), entries.findById(entry.getId(), USER).orElseThrow().getFolderId());
        click(card, "⚙️ Дії");
        click(card, "📁 Перемістити");
        picker = chat.sequence;
        click(picker, "＋ Створити папку");
        input("Архів");
        click(picker, "Перемістити сюди");
        assertTrue(chat.screens.get(card).text().contains("Архів"));
        assertFalse(chat.screens.containsKey(picker));
        click(list, "Закрити список");
        assertTrue(chat.screens.containsKey(card));
        click(card, "⚙️ Дії");
        click(card, "Сховати з чату");
        assertFalse(chat.screens.containsKey(card));
        assertEquals("Архів", folders.path(USER, entries.findById(entry.getId(), USER).orElseThrow().getFolderId()).getLast().name());
    }

    /**
     * Гортає список предків і переходить до «Усі записи». Перевіряє повторне використання того самого
     * повідомлення замість створення кількох меню.
     */
    @Test void pagedAncestorsAndAllEntriesStayInOneMessage() {
        Long parent = null;
        for (int i = 1; i <= 13; i++) parent = folders.create(USER, parent, "Рівень " + i);
        assertEquals(13, folders.path(USER, parent).size());
        for (int i = 0; i < 7; i++) entries.createEntry(USER, "Запис " + i, "Опис");
        menu.folders().execute(new IncomingMessage(USER, USER, "/folders"));
        int list = chat.sequence;
        for (int i = 1; i <= 13; i++) click(list, "📁 Рівень " + i);
        click(list, "🧭 Шлях");
        click(list, "Наступна →");
        click(list, "📁 Рівень 7");
        assertTrue(chat.screens.get(list).text().startsWith("Рівень 7\n"));
        click(list, "🧭 Шлях");
        click(list, "🏠 Усі папки");
        click(list, "📄 Усі записи");
        click(list, "Наступна →");
        click(list, "Період");
        click(list, "За сьогодні");
        click(list, "⬅️ До папок");
        assertEquals("Папки", chat.screens.get(list).text());
        assertEquals(list, chat.sequence);
    }

    /**
     * Видаляє папку з вкладеною структурою та перевіряє перенесення саме прямих нащадків. Чужі елементи
     * не повинні потрапляти під операцію.
     */
    @Test void deletionPromotesOnlyDirectChildrenAndChecksOwnership() {
        long root = folders.create(USER, null, "Корінь");
        long middle = folders.create(USER, root, "Середня");
        long leaf = folders.create(USER, middle, "Лист");
        var direct = entries.createEntry(USER, "Прямий", "Опис", middle);
        var nested = entries.createEntry(USER, "Глибокий", "Опис", leaf);
        long other = USER + 1;
        assertThrows(IllegalArgumentException.class, () -> folders.moveEntry(other, direct.getId(), null));
        assertThrows(IllegalArgumentException.class, () -> entries.createEntry(other, "Чужий", "Опис", leaf));
        assertThrows(IllegalArgumentException.class, () -> folders.create(other, leaf, "Чужа"));
        assertThrows(IllegalArgumentException.class, () -> folders.deleteAndPromote(other, middle));
        assertThrows(IllegalArgumentException.class, () -> folders.path(other, leaf));
        long theirs = folders.create(other, null, "Інша");
        assertThrows(IllegalArgumentException.class, () -> folders.moveEntry(USER, direct.getId(), theirs));
        assertEquals(1, folders.contents(USER, middle).entries());
        assertEquals(1, folders.contents(USER, middle).folders());
        assertEquals(root, folders.deleteAndPromote(USER, middle));
        assertEquals(List.of("Корінь", "Лист"), folders.path(USER, leaf).stream().map(f -> f.name()).toList());
        assertEquals(root, entries.findById(direct.getId(), USER).orElseThrow().getFolderId());
        assertNull(folders.deleteAndPromote(USER, root));
        assertNull(entries.findById(direct.getId(), USER).orElseThrow().getFolderId());
        assertEquals(leaf, entries.findById(nested.getId(), USER).orElseThrow().getFolderId());
        assertNull(folders.path(USER, leaf).getLast().parentId());
        assertEquals(1, folders.page(USER, null, Listing.ENTRIES, 0, 5).size());
    }

    /**
     * Перевіряє, що відкриття меню перейменування або видалення саме по собі не змінює дані. Зміна
     * відбувається після відповідного введення або підтвердження.
     */
    @Test void renameAndDeleteRequireExplicitUserActions() {
        long root = folders.create(USER, null, "Початкова");
        var entry = entries.createEntry(USER, "Запис", "Текст", root);
        menu.folders().execute(new IncomingMessage(USER, USER, "/folders"));
        int list = chat.sequence;
        click(list, "📁 Початкова");
        click(list, "⚙️ Дії з папкою");
        click(list, "Перейменувати");
        input("x".repeat(65));
        assertTrue(chat.screens.get(list).text().contains("64"));
        input("Нова");
        assertEquals("Нова", chat.screens.get(list).text());
        click(list, "⚙️ Дії з папкою");
        click(list, "Видалити папку");
        assertTrue(chat.screens.get(list).text().contains("Записи (1)"));
        assertTrue(chat.screens.get(list).text().contains(FolderMenu.UNFILED));
        click(list, "Скасувати");
        assertEquals(root, entries.findById(entry.getId(), USER).orElseThrow().getFolderId());
        click(list, "⚙️ Дії з папкою");
        click(list, "Видалити папку");
        click(list, "Видалити папку");
        assertEquals("Папки", chat.screens.get(list).text());
        click(list, FolderMenu.UNFILED);
        assertTrue(chat.screens.get(list).buttons().stream().anyMatch(b -> b.text().startsWith("📄 Запис · ")));
    }

    /**
     * Додає обмеження H2, яке забороняє перенесення підпапки в корінь. Перевіряє, що після відкату і
     * запис, і підпапка залишаються в початковій папці.
     *
     * @throws Exception якщо підготовка обмеження H2 завершилася помилкою
     */
    @Test void failedPromotionRollsBackEntryAndFolderChanges() throws Exception {
        long root = folders.create(USER, null, "Root");
        long child = folders.create(USER, root, "Child");
        var entry = entries.createEntry(USER, "Запис", "Опис", root);
        try (var connection = db.getConnection(); var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE diary_folder ADD CONSTRAINT test_failure CHECK (name <> 'Child' OR parent_id IS NOT NULL)");
        }
        assertThrows(com.diary.repository.RepositoryException.class, () -> folders.deleteAndPromote(USER, root));
        assertEquals(root, entries.findById(entry.getId(), USER).orElseThrow().getFolderId());
        assertEquals(root, folders.path(USER, child).getLast().parentId());
    }

    /**
     * Створює змішаний список папок і записів на кілька сторінок. Перевіряє, що папки йдуть перед
     * записами, а нові записи мають пріоритет у своїй групі.
     */
    @Test void pagedMixedContentsPutFoldersFirstAndKeepNewestEntries() {
        long root = folders.create(USER, null, "Root");
        for (int i = 0; i < 4; i++) folders.create(USER, root, "Folder " + i);
        for (int i = 0; i < 4; i++) entries.createEntry(USER, "Entry " + i, "Body", root);
        var first = folders.page(USER, root, Listing.BOTH, 0, 5);
        var second = folders.page(USER, root, Listing.BOTH, 5, 5);
        assertEquals(List.of("Folder 0", "Folder 1", "Folder 2", "Folder 3", "Entry 3"),
                first.stream().map(item -> item.name()).toList());
        assertEquals(List.of("Entry 2", "Entry 1", "Entry 0"), second.stream().map(item -> item.name()).toList());
    }

    /**
     * Натискає застарілу або чужу кнопку видалення та перевіряє, що дані не змінюються. Приховування
     * вихідної картки закриває лише її вибір папки.
     */
    @Test void aStaleOrForeignCallbackCannotDeleteAndHiddenCardCancelsItsPicker() {
        long root = folders.create(USER, null, "Тека");
        var entry = entries.createEntry(USER, "План", "Текст", root);
        menu.folders().execute(new IncomingMessage(USER, USER, "/folders"));
        int list = chat.sequence;
        click(list, "📁 Тека");
        click(list, "⚙️ Дії з папкою");
        click(list, "Видалити папку");
        String obsolete = chat.screens.get(list).buttons().getFirst().data();
        menu.callback(USER + 1, USER, list, "", "foreign", obsolete);
        assertEquals("Тека", folders.path(USER, root).getLast().name());
        click(list, "Скасувати");
        menu.callback(USER, USER, list, "", "repeat", obsolete);
        assertEquals("Тека", folders.path(USER, root).getLast().name());

        String entryLabel = chat.screens.get(list).buttons().stream()
                .filter(button -> button.text().startsWith("📄 План")).findFirst().orElseThrow().text();
        click(list, entryLabel);
        int card = chat.sequence;
        click(card, "⚙️ Дії");
        click(card, "📁 Перемістити");
        int picker = chat.sequence;
        click(card, "⚙️ Дії");
        click(card, "Сховати з чату");
        assertFalse(chat.screens.containsKey(picker));
        assertFalse(chat.screens.containsKey(card));
        assertTrue(chat.screens.containsKey(list));
        assertEquals(root, entries.findById(entry.getId(), USER).orElseThrow().getFolderId());
    }

    /**
     * Відкриває корінь і папку з картки. Перевіряє, що обидва меню з’являються нижче за відкриті картки й
     * не прибирають їх.
     */
    @Test void rootAndContainingFolderAlwaysAppearBelowOpenCards() {
        long folder = folders.create(USER, null, "Навчання");
        var entry = entries.createEntry(USER, "<Весна & літо>", "День", folder);
        menu.folders().execute(new IncomingMessage(USER, USER, FolderMenu.BUTTON));
        int old = chat.sequence;
        click(old, "📁 Навчання");
        assertEquals("Навчання", chat.screens.get(old).text());
        menu.showCard(USER, USER, entry.getId());
        int card = chat.sequence;
        menu.folders().execute(new IncomingMessage(USER, USER, FolderMenu.BUTTON));
        int root = chat.sequence;
        assertTrue(root > card);
        assertEquals("Папки", chat.screens.get(root).text());
        assertFalse(chat.screens.containsKey(old));
        click(root, "📄 Усі записи");
        // An old card must resolve the destination again after another session moves its entry.
        folders.moveEntry(USER, entry.getId(), null);
        click(card, "⚙️ Дії");
        click(card, "До папки");
        assertTrue(chat.sequence > root);
        assertEquals(FolderMenu.UNFILED, chat.screens.get(chat.sequence).text());
        assertFalse(chat.screens.containsKey(root));
        assertTrue(chat.screens.containsKey(card));
    }

    /**
     * Розгортає довгий запис і згортає його з продовження. Перевіряє повернення на початкову сторінку та
     * прибирання тільки частин цієї картки.
     */
    @Test void expandedCardCollapsesToItsOriginalPageAndRemovesOnlyItsContinuationMessages() {
        String text = "🙂".repeat(1850) + "<&>\\n" + "аб".repeat(3500);
        var entry = entries.createEntry(USER, "📚 <Щоденник>", text);
        menu.showCard(USER, USER, entry.getId());
        int card = chat.sequence;
        assertEquals(List.of("← Попередня", "Наступна →", "📖 Показати весь запис", "⚙️ Дії"), labels(card));
        click(card, "Наступна →");
        String page = chat.screens.get(card).text();
        assertTrue(page.contains("📁 Папка: Без папки"));
        assertTrue(page.endsWith("Сторінка 2 з 5"));
        click(card, "⚙️ Дії");
        assertEquals(List.of("✏️ Редагувати", "📁 Перемістити",
                "До папки", "Сховати з чату", "🗑 Видалити запис", "Закрити дії"), labels(card));
        assertEquals(List.of(false, true, false, true, false, false),
                chat.screens.get(card).buttons().stream().map(MessageGateway.Button::sameRow).toList());
        click(card, "Закрити дії");
        click(card, "📖 Показати весь запис");
        int lastPart = chat.sequence;
        StringBuilder full = new StringBuilder(chat.screens.get(card).text().split("\n\n", 2)[1]);
        for (int id = card + 1; id <= lastPart; id++) {
            var part = chat.screens.get(id).text();
            assertTrue(part.length() <= 4096);
            full.append(part.substring("Продовження запису\n\n".length()));
        }
        assertEquals(text, full.toString());
        assertEquals(List.of("Згорнути запис", "⚙️ Дії"), labels(card));
        assertFalse(chat.screens.get(card).text().contains("Сторінка"));
        click(card, "⚙️ Дії");
        click(card, "Закрити дії");
        assertEquals(List.of("Згорнути запис", "⚙️ Дії"), labels(card));
        menu.showCard(USER, USER, entry.getId());
        int another = chat.sequence;
        click(another, "📖 Показати весь запис");
        int otherLastPart = chat.sequence;
        assertEquals(List.of("Згорнути запис"), labels(lastPart));
        click(lastPart, "Згорнути запис");
        assertEquals(page, chat.screens.get(card).text());
        for (int id = card + 1; id <= lastPart; id++) assertFalse(chat.screens.containsKey(id));
        assertTrue(chat.screens.containsKey(another));
        assertTrue(chat.screens.containsKey(otherLastPart));
        menu.callback(USER, USER, lastPart, "", "late", "collapse");
        assertTrue(chat.screens.containsKey(otherLastPart));
        click(another, "Згорнути запис");
        assertFalse(chat.screens.containsKey(otherLastPart));
        click(card, "← Попередня");
        assertTrue(chat.screens.get(card).text().endsWith("🙂".repeat(1800) + "\n\nСторінка 1 з 5"));
    }

    /**
     * Перевіряє скасування через нижню та inline-кнопку. Обидві захищають введені частини, а продовження
     * залишає їх у чернетці.
     */
    @Test void bothCancelButtonsProtectTheSameDraftAndContinuePreservesItsParts() {
        menu.startCreation(new IncomingMessage(USER, USER, "/new"), null, "");
        input("Вечір");
        int prompt = chat.sequence;
        input("Перша");
        input("Друга");
        click(prompt, "Скасувати");
        int confirmation = chat.sequence;
        assertEquals(List.of("Продовжити запис", "Відкинути чернетку"), labels(confirmation));
        assertTrue(chat.screens.get(confirmation).buttons().getLast().sameRow());
        input("Скасувати");
        assertEquals(confirmation, chat.sequence);
        click(confirmation, "Продовжити запис");
        assertFalse(chat.screens.containsKey(confirmation));
        assertTrue(chat.screens.get(prompt).text().contains("Отримано частин: 2"));
        menu.callback(USER, USER, confirmation, "", "late", "discard");
        input("Третя");
        input("Зберегти");
        assertEquals("Перша Друга Третя", entries.findAllByUserId(USER).getFirst().getContent());
    }

    /**
     * Порівнює порожню чернетку й чернетку лише з назвою. Першу можна закрити одразу, а введена назва
     * потребує підтвердження.
     */
    @Test void titleAloneIsProtectedWhileAnEmptyDraftClosesImmediately() {
        menu.startCreation(new IncomingMessage(USER, USER, "/new"), null, "");
        input("Скасувати");
        assertFalse(menu.handleText(new IncomingMessage(USER, USER, "поза чернеткою")));
        menu.startCreation(new IncomingMessage(USER, USER, "/new"), null, "");
        input("Тільки назва");
        int prompt = chat.sequence;
        input("Скасувати");
        click(chat.sequence, "Відкинути чернетку");
        assertFalse(chat.screens.containsKey(prompt));
        assertTrue(entries.findAllByUserId(USER).isEmpty());
    }

    /**
     * Починає редагування наявного запису. Продовження залишає чернетку, а відкидання не змінює раніше
     * збережений текст.
     */
    @Test void editingCanContinueOrDiscardWithoutChangingSavedText() {
        var entry = entries.createEntry(USER, "Назва", "Початковий опис");
        menu.showCard(USER, USER, entry.getId());
        int card = chat.sequence;
        click(card, "⚙️ Дії");
        click(card, "✏️ Редагувати");
        chat.click(menu, card, "Змінити опис");
        assertEquals("Надішли опис, потім натисни «Зберегти».", chat.toast);
        int prompt = chat.sequence;
        input("Інший опис");
        input("Скасувати");
        click(chat.sequence, "Продовжити запис");
        click(prompt, "Скасувати");
        click(chat.sequence, "Відкинути чернетку");
        assertEquals("Початковий опис", entries.findById(entry.getId(), USER).orElseThrow().getContent());
        assertTrue(chat.screens.get(card).text().endsWith("Початковий опис"));
    }

    /**
     * Імітує натискання «Останні» через звичайний маршрут взаємодії з ботом.
     */
    private void recent() {
        var message = new IncomingMessage(USER, USER, "🕘 Останні");
        var router = new CommandRouter(List.of(menu), chat);
        assertTrue(router.isMainMenuAction(message));
        menu.navigate(message, () -> router.route(message));
    }

    /**
     * Відкриває спільний список і переходить на іншу сторінку або фільтр. «Останні» повертає першу
     * сторінку за весь час, не закриваючи відкриті картки.
     */
    @Test void recentResetsTheSharedListAndKeepsOpenCards() {
        for (int i = 1; i <= 7; i++) entries.createEntry(USER, "Запис " + i, "Короткий текст");
        menu.folders().execute(new IncomingMessage(USER, USER, FolderMenu.BUTTON));
        int original = chat.sequence;
        click(original, "📄 Усі записи");
        click(original, "Наступна →");
        click(original, "Період");
        click(original, "За сьогодні");
        click(original, "Запис 7");
        int card = chat.sequence;
        assertEquals(List.of("⚙️ Дії"), labels(card));
        assertFalse(chat.screens.get(card).text().contains("Сторінка"));
        recent();
        int first = chat.sequence;
        assertFalse(chat.screens.containsKey(original));
        assertEquals(List.of("Запис 7", "Запис 6", "Запис 5", "Запис 4", "Запис 3"),
                labels(first).stream().limit(5).map(label -> label.split(" · ")[0]).toList());
        click(first, "Наступна →");
        recent();
        assertFalse(chat.screens.containsKey(first));
        assertTrue(chat.screens.get(chat.sequence).text().endsWith("сторінка 1"));
        assertTrue(chat.screens.containsKey(card));
    }

    /**
     * Порівнює справді порожній щоденник і порожній результат за періодом. Підказка про перший запис
     * належить лише першому випадку.
     */
    @Test void firstEntryHintIsOnlyForAnEmptyDiary() {
        recent();
        assertTrue(chat.screens.get(chat.sequence).text().contains("створити перший запис"));
        var past = Clock.offset(Clock.system(EntryService.DIARY_ZONE), java.time.Duration.ofDays(-45));
        new EntryService(new JdbcEntryRepository(db), past).createEntry(USER, "Давній запис", "Текст");
        recent();
        int list = chat.sequence;
        click(list, "Період");
        click(list, "За сьогодні");
        assertEquals("Записи за сьогодні\nЗа цей період записів немає.", chat.screens.get(list).text());
    }

    /**
     * Натискає «Останні» під час незавершеного введення. Перевіряє, що переходу не відбувається без
     * рішення власника й введений текст не губиться.
     */
    @Test void recentPreservesAnUnfinishedDraftUntilTheOwnerDecides() {
        menu.startCreation(new IncomingMessage(USER, USER, "/new"), null, null);
        input("Чернетка");
        input("Початок");
        recent();
        click(chat.sequence, "Продовжити запис");
        input("Кінець");
        input("Зберегти");
        assertEquals("Початок Кінець", entries.findAllByUserId(USER).getFirst().getContent());
    }

    /**
     * Натискає «Останні» під час редагування, продовжує введення та зберігає зміни. Перевіряє збереження
     * вже введеної частини.
     */
    @Test void recentLetsTheOwnerContinueEditingBeforeSaving() {
        var entry = entries.createEntry(USER, "План", "Збережений опис");
        menu.showCard(USER, USER, entry.getId());
        int card = chat.sequence;
        click(card, "⚙️ Дії");
        click(card, "✏️ Редагувати");
        chat.click(menu, card, "Змінити опис");
        input("Перший рядок");
        recent();
        assertEquals("Збережений опис", entries.findById(entry.getId(), USER).orElseThrow().getContent());
        click(chat.sequence, "Продовжити запис");
        input("Другий рядок");
        input("Зберегти");
        assertEquals("Перший рядок Другий рядок", entries.findById(entry.getId(), USER).orElseThrow().getContent());
    }

    /**
     * Відмовляється від видалення у повному перегляді. Продовження лишаються тими самими, а згортання
     * повертає на вихідну сторінку.
     */
    @Test void keepingAnExpandedEntryPreservesEveryContinuationAndRestoresItsPage() {
        var entry = entries.createEntry(USER, "Мій запис", "абзац ".repeat(1700));
        menu.showCard(USER, USER, entry.getId());
        int card = chat.sequence;
        click(card, "Наступна →");
        var page = chat.screens.get(card);
        click(card, "📖 Показати весь запис");
        var expanded = java.util.Map.copyOf(chat.screens);
        int last = chat.sequence;
        assertTrue(last >= card + 2);
        click(card, "⚙️ Дії");
        click(card, "🗑 Видалити запис");
        assertEquals("Видалити “Мій запис”? Цю дію не можна скасувати.", chat.screens.get(card).text());
        for (int id = card + 1; id <= last; id++) assertEquals(expanded.get(id), chat.screens.get(id));
        click(card, "Залишити запис");
        assertEquals(last, chat.sequence);
        assertEquals(expanded, chat.screens);
        click(last, "Згорнути запис");
        assertEquals(page, chat.screens.get(card));
        click(card, "⚙️ Дії");
        click(card, "🗑 Видалити запис");
        click(card, "Залишити запис");
        assertEquals(page, chat.screens.get(card));
    }

    /**
     * Перевіряє видалення тільки після чинного підтвердження з належної картки та від її власника.
     * Попередні чи повторні натискання не видаляють інші записи.
     */
    @Test void permanentDeletionRequiresALiveConfirmationFromThisOwnerAndCard() {
        var entry = entries.createEntry(USER, "Ціль", "абзац ".repeat(1000));
        var other = entries.createEntry(USER, "Інший", "Текст");
        menu.showCard(USER, USER, other.getId());
        int otherCard = chat.sequence;
        menu.showCard(USER, USER, entry.getId());
        int card = chat.sequence;
        click(card, "📖 Показати весь запис");
        int last = chat.sequence;
        click(card, "⚙️ Дії");
        click(card, "🗑 Видалити запис");
        assertEquals(List.of("Залишити запис", "Видалити назавжди"), labels(card));
        var button = chat.screens.get(card).buttons().getLast();
        assertTrue(button.sameRow());
        menu.callback(USER + 1, USER, card, "", "foreign", button.data());
        menu.callback(USER, USER, otherCard, "", "other", button.data());
        assertTrue(entries.findById(entry.getId(), USER).isPresent());
        click(card, "Залишити запис");
        menu.callback(USER, USER, card, "", "stale", button.data());
        assertTrue(entries.findById(entry.getId(), USER).isPresent());
        click(card, "⚙️ Дії");
        click(card, "🗑 Видалити запис");
        click(card, "Видалити назавжди");
        assertFalse(chat.screens.containsKey(last));
        assertTrue(entries.findById(entry.getId(), USER).isEmpty());
        assertTrue(entries.findById(other.getId(), USER).isPresent());
        assertTrue(chat.screens.containsKey(otherCard));
    }

    /**
     * Читає видимі підписи кнопок вибраного повідомлення у тестовому чаті.
     *
     * @param message ID повідомлення, з якого читають або натискають кнопку
     * @return видимі підписи кнопок зазначеного повідомлення
     */
    private List<String> labels(int message) {
        return chat.screens.get(message).buttons().stream().map(MessageGateway.Button::text).toList();
    }

    /**
     * Імітує натискання кнопки з конкретним підписом на вказаному повідомленні.
     *
     * @param message ID повідомлення, з якого читають або натискають кнопку
     * @param label видимий підпис кнопки, яку потрібно натиснути або знайти
     */
    private void click(int message, String label) {
        chat.click(menu, message, label);
        assertNull(chat.toast);
    }

    /**
     * Передає текст від тестового користувача у звичайний маршрут вводу меню.
     *
     * @param text тестовий текст повідомлення
     */
    private void input(String text) {
        assertTrue(menu.handleText(new IncomingMessage(USER, USER, text)));
    }
}
