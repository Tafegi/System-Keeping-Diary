package com.diary.repository;

import com.diary.domain.DiaryEntry;
import com.diary.domain.EntryStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.diary.bot.entry.EntryMenu;
import com.diary.bot.routing.IncomingMessage;
import com.diary.bot.ui.MessageGateway;
import com.diary.service.EntryService;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.function.Consumer;

import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;


/**
 * Інтеграційно перевіряє SQL для записів на H2: збереження й читання, оновлення схеми, ізоляцію
 * власника та поведінку меню на реальних даних.
 */
class JdbcEntryRepositoryTest {

    private static final String H2_URL = "jdbc:h2:mem:diary_test;DB_CLOSE_DELAY=-1";
    private static final String H2_USER = "sa";
    private static final String H2_PASSWORD = ""; 
    private static final String SCHEMA_RESOURCE = "/schema.sql";
    private static final String DROP_TABLE_SQL = "DROP TABLE IF EXISTS entry";

    private static final long USER_ID = 1L;
    private static final long OTHER_USER_ID = 2L;
    private static final long UNKNOWN_ID = 999_999L;

    private static final String TITLE = "День у Львові";
    private static final String CONTENT = "Гуляв містом.";
    private static final LocalDate DATE = LocalDate.of(2026, 11, 17);
    private static final LocalDateTime CREATED_AT = LocalDateTime.of(2026, 11, 17, 10, 30);

    private DatabaseConnection databaseConnection;
    private JdbcEntryRepository repository;

    /**
     * Налаштовує підключення до H2, відновлює початкову схему й створює репозиторій для перевірок.
     *
     * @throws SQLException якщо не вдалося створити початкову схему H2
     */
    @BeforeEach
    void setUp() throws SQLException {
        databaseConnection = new DatabaseConnection(H2_URL, H2_USER, H2_PASSWORD);
        recreateSchema();
        repository = new JdbcEntryRepository(databaseConnection);
    }

    /**
     * Видаляє тестову таблицю записів і заново застосовує SQL-схему для незалежного запуску сценарію.
     *
     * @throws SQLException якщо H2 відхилила видалення таблиці або застосування схеми
     */
    private void recreateSchema() throws SQLException {
        try (Connection connection = databaseConnection.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(DROP_TABLE_SQL);
            statement.execute(readSchema());
        }
    }

    /**
     * Читає тестову SQL-схему з classpath у UTF-8; відсутність ресурсу або помилка читання зупиняє
     * підготовку тесту.
     *
     * @return текст SQL-схеми з ресурсів
     * @throws IllegalStateException якщо ресурсу зі схемою немає
     * @throws UncheckedIOException якщо ресурс не вдалося прочитати
     */
    private String readSchema() {
        try (InputStream input = getClass().getResourceAsStream(SCHEMA_RESOURCE)) {
            if (input == null) {
                throw new IllegalStateException(SCHEMA_RESOURCE + " not found on classpath");
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Імітує таблицю зі старою схемою й застосовує оновлення. Перевіряє збереження старих даних,
     * відсутність початкової папки та часу зміни, ізоляцію користувачів і можливість редагування.
     *
     * @throws SQLException якщо підготовка або застосування схеми завершилися SQL-помилкою
     */
    @Test
    void schemaUpgradesExistingTableWithoutLosingEntries() throws SQLException {
        var original = addEntry(USER_ID);
        try (Connection connection = databaseConnection.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE entry DROP COLUMN updated_at");
            statement.execute("DROP INDEX idx_entry_folder");
            statement.execute("ALTER TABLE entry DROP COLUMN folder_id");
            statement.execute(readSchema());
            statement.execute(readSchema());
        }

        var retained = repository.findById(original.getId(), USER_ID).orElseThrow();
        assertEquals(TITLE, retained.getTitle());
        assertNull(retained.getFolderId());
        assertEquals(CONTENT, retained.getContent());
        assertNull(retained.getUpdatedAt());
        assertTrue(repository.findById(original.getId(), OTHER_USER_ID).isEmpty());
        assertTrue(repository.rename(original.getId(), USER_ID, "Нова назва"));
        var edited = repository.findById(original.getId(), USER_ID).orElseThrow();
        assertEquals("Нова назва", edited.getTitle());
        assertNotNull(edited.getUpdatedAt());
    }

    /**
     * Повертає побудовник запису з фіксованими текстом і датою для заданого власника.
     *
     * @param userId ідентифікатор власника запису
     * @return побудовник із валідними тестовими полями
     */
    private DiaryEntry.Builder entryBuilder(long userId) {
        return new DiaryEntry.Builder()
                .userId(userId)
                .title(TITLE)
                .content(CONTENT)
                .date(DATE)
                .createdAt(CREATED_AT);
    }

    /**
     * Створює та зберігає тестовий запис через справжній репозиторій H2.
     *
     * @param userId ідентифікатор власника запису
     * @return підготовлений тестовий запис
     */
    private DiaryEntry addEntry(long userId) {
        return repository.add(entryBuilder(userId).build());
    }

    /**
     * Порівнює фактичне перейменування зі збереженням тих самих полів. Лише реальна зміна має встановити
     * updatedAt, а createdAt лишається незмінним.
     */
    @Test
    void editTimestampChangesOnlyWhenSavedTextChanges() {
        long id = addEntry(USER_ID).getId();
        assertTrue(repository.update(id, USER_ID, TITLE, CONTENT));
        assertEquals(null, repository.findById(id, USER_ID).orElseThrow().getUpdatedAt());
        assertTrue(repository.rename(id, USER_ID, "Нова назва"));
        var edited = repository.findById(id, USER_ID).orElseThrow();
        assertTrue(edited.getUpdatedAt() != null);
        assertEquals(CREATED_AT, edited.getCreatedAt());
        assertTrue(repository.rename(id, USER_ID, "Нова назва"));
        assertTrue(repository.changeContent(id, USER_ID, CONTENT));
        assertTrue(repository.update(id, USER_ID, "Нова назва", CONTENT));
        assertEquals(edited, repository.findById(id, USER_ID).orElseThrow());
    }

    // --- add ---

    /**
     * Додає новий запис і перевіряє, що база присвоїла йому ID замість службового значення незбереженого
     * запису.
     */
    @Test
    void add_returnsEntryWithGeneratedId() {
        DiaryEntry saved = addEntry(USER_ID);

        assertNotEquals(DiaryEntry.NOT_SAVED_ID, saved.getId());
    }

    /**
     * Додає два записи з однаковими рештою полів і перевіряє різні ID.
     */
    @Test
    void add_twoEntries_getDifferentIds() {
        DiaryEntry first = addEntry(USER_ID);
        DiaryEntry second = addEntry(USER_ID);

        assertNotEquals(first.getId(), second.getId());
    }

    // --- findById ---

    /**
     * Повторно читає запис за згенерованим ID того самого власника. Очікує рівний об’єкт після
     * перетворення рядка JDBC.
     */
    @Test
    void findById_afterAdd_returnsEqualEntry() {
        DiaryEntry saved = addEntry(USER_ID);

        DiaryEntry loaded = repository.findById(saved.getId(), USER_ID).orElseThrow();

        assertEquals(saved, loaded);
    }

    /**
     * Зберігає архівний статус і перевіряє, що після повторного читання він не підміняється стандартним.
     */
    @Test
    void findById_keepsStatus() {
        DiaryEntry saved = repository.add(entryBuilder(USER_ID).status(EntryStatus.ARCHIVED).build());

        DiaryEntry loaded = repository.findById(saved.getId(), USER_ID).orElseThrow();

        assertEquals(EntryStatus.ARCHIVED, loaded.getStatus());
    }

    /**
     * Зберігає назву максимальної допустимої довжини й перевіряє, що база не скоротила її.
     */
    @Test
    void findById_keepsTitleOfMaxLength() {
        String longTitle = "a".repeat(DiaryEntry.MAX_TITLE_LENGTH);
        DiaryEntry saved = repository.add(entryBuilder(USER_ID).title(longTitle).build());

        DiaryEntry loaded = repository.findById(saved.getId(), USER_ID).orElseThrow();

        assertEquals(longTitle, loaded.getTitle());
    }

    /**
     * Зберігає кирилицю, лапки та символи SQL як звичайний текст. Повторне читання має відтворити
     * дослівні поля.
     */
    @Test
    void findById_keepsCyrillicQuotesAndSqlCharacters() {
        String trickyTitle = "Це'й \"тест\"; DROP TABLE entry; --";
        String trickyContent = "Рядок 1\nРядок 2 'лапки' \"подвійні\" ї є і ґ";
        DiaryEntry saved = repository.add(
                entryBuilder(USER_ID).title(trickyTitle).content(trickyContent).build());

        DiaryEntry loaded = repository.findById(saved.getId(), USER_ID).orElseThrow();

        assertEquals(trickyTitle, loaded.getTitle());
        assertEquals(trickyContent, loaded.getContent());
    }

    /**
     * Шукає неіснуючий запис і перевіряє порожній Optional замість сторонніх даних.
     */
    @Test
    void findById_unknownId_returnsEmpty() {
        Optional<DiaryEntry> result = repository.findById(UNKNOWN_ID, USER_ID);

        assertTrue(result.isEmpty());
    }

    /**
     * Шукає існуючий запис під ID іншого користувача. Репозиторій має повертати порожній результат.
     */
    @Test
    void findById_entryOfOtherUser_returnsEmpty() {
        DiaryEntry saved = addEntry(USER_ID);

        Optional<DiaryEntry> result = repository.findById(saved.getId(), OTHER_USER_ID);

        assertTrue(result.isEmpty());
    }

    // --- findAllByUserId ---

    /**
     * Запитує список записів у порожній базі. Очікує порожній список.
     */
    @Test
    void findAllByUserId_emptyDatabase_returnsEmptyList() {
        List<DiaryEntry> result = repository.findAllByUserId(USER_ID);

        assertTrue(result.isEmpty());
    }

    /**
     * Зберігає кілька записів одного власника. У вибірці мають бути всі підготовлені записи.
     */
    @Test
    void findAllByUserId_returnsAllEntriesOfUser() {
        DiaryEntry first = addEntry(USER_ID);
        DiaryEntry second = addEntry(USER_ID);

        List<DiaryEntry> result = repository.findAllByUserId(USER_ID);

        assertEquals(2, result.size());
        assertTrue(result.contains(first));
        assertTrue(result.contains(second));
    }

    /**
     * Додає записи різних користувачів. Список повинен містити тільки записи запитаного власника.
     */
    @Test
    void findAllByUserId_doesNotReturnEntriesOfOtherUsers() {
        DiaryEntry own = addEntry(USER_ID);
        addEntry(OTHER_USER_ID);

        List<DiaryEntry> result = repository.findAllByUserId(USER_ID);

        assertEquals(List.of(own), result);
    }

    /**
     * Зберігає записи з різними датами та перевіряє сортування від новішої дати до старішої.
     */
    @Test
    void findAllByUserId_ordersNewestDateFirst() {
        DiaryEntry older = repository.add(entryBuilder(USER_ID).date(DATE.minusDays(5)).build());
        DiaryEntry newer = repository.add(entryBuilder(USER_ID).date(DATE).build());

        List<DiaryEntry> result = repository.findAllByUserId(USER_ID);

        assertEquals(List.of(newer, older), result);
    }

    /**
     * Для двох записів з однаковою датою перевіряє, що пізніше доданий іде першим.
     */
    @Test
    void findAllByUserId_sameDate_laterAddedFirst() {
        DiaryEntry first = addEntry(USER_ID);
        DiaryEntry second = addEntry(USER_ID);

        List<DiaryEntry> result = repository.findAllByUserId(USER_ID);

        assertEquals(List.of(second, first), result);
    }

    /**
     * Спочатку намагається оновити чужий запис, а потім виконує оновлення від імені власника. Перевіряє
     * захист тексту та незмінність часу й дати створення.
     */
    @Test
    void update_changesTextOnlyForOwner() {
        DiaryEntry entry = addEntry(USER_ID);
        long id = entry.getId();

        assertFalse(repository.update(id, OTHER_USER_ID, "Чужий", "Текст"));
        assertEquals(entry, repository.findById(id, USER_ID).orElseThrow());

        assertTrue(repository.update(id, USER_ID, "Новий заголовок", "Новий текст"));

        DiaryEntry updated = repository.findById(id, USER_ID).orElseThrow();
        assertEquals("Новий заголовок", updated.getTitle());
        assertEquals("Новий текст", updated.getContent());
        assertEquals(entry.getDate(), updated.getDate());
        assertEquals(entry.getCreatedAt(), updated.getCreatedAt());
    }

    /**
     * Перевіряє, що інший користувач не може видалити запис. Справжній власник видаляє його один раз,
     * після чого повторне видалення повертає false.
     */
    @Test
    void delete_removesOnlyOwnersEntry() {
        long id = addEntry(USER_ID).getId();

        assertFalse(repository.delete(id, OTHER_USER_ID));
        assertTrue(repository.findById(id, USER_ID).isPresent());

        assertTrue(repository.delete(id, USER_ID));
        assertTrue(repository.findById(id, USER_ID).isEmpty());
        assertFalse(repository.delete(id, USER_ID));
    }

    /**
     * Проганяє фільтрацію, гортання, редагування й підтвердження видалення через меню з реальною H2.
     * Перевіряє межу календарного періоду, ізоляцію користувачів і збереження фрагментів довгого опису.
     */
    @Test
    void menuFiltersPagesEditsAndDeletesSelectedEntry() {
        var clock = Clock.fixed(CREATED_AT.toInstant(ZoneOffset.UTC), ZoneOffset.UTC);
        var service = new EntryService(repository, clock);
        var gateway = mock(MessageGateway.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        var menu = new EntryMenu(service, gateway);
        var buttons = new ArrayList<MessageGateway.Button>();

        var sent = new java.util.concurrent.atomic.AtomicInteger(100);
        var source = new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(call -> {
            buttons.clear();
            buttons.addAll(call.getArgument(2));
            source.set(sent.incrementAndGet());
            return source.get();
        }).when(gateway).sendMenu(eq(USER_ID), anyString(), anyList());

        doAnswer(call -> {
            buttons.clear();
            buttons.addAll(call.getArgument(3));
            source.set(call.getArgument(1));
            return source.get();
        }).when(gateway).editMenu(eq(USER_ID), org.mockito.ArgumentMatchers.anyInt(), anyString(), anyList());
        doAnswer(call -> {
            buttons.clear();
            buttons.addAll(call.getArgument(2));
            source.set(call.getArgument(1));
            return null;
        }).when(gateway).editButtons(eq(USER_ID), org.mockito.ArgumentMatchers.anyInt(), anyList());

        Consumer<String> click = label -> {
            var button = buttons.stream()
                    .filter(b -> label.equals(b.text()))
                    .findFirst()
                    .orElseThrow();
            menu.callback(USER_ID, USER_ID, source.get(), TITLE, "callback", button.data());
        };

        var first = addEntry(USER_ID);
        var sameDayEntries = new ArrayList<DiaryEntry>();
        for (int i = 0; i < 5; i++) {
            sameDayEntries.add(addEntry(USER_ID));
        }
        addEntry(OTHER_USER_ID);

        var boundary = repository.add(entryBuilder(USER_ID).date(DATE.minusDays(6)).build());
        repository.add(entryBuilder(USER_ID).date(DATE.minusDays(7)).build());

        assertEquals(8, service.findPage(USER_ID, 0, 0, 10).size());
        assertEquals(boundary, service.findPage(USER_ID, 7, 0, 10).getLast());
        assertEquals(6, service.findPage(USER_ID, 1, 0, 10).size());

        menu.execute(new IncomingMessage(USER_ID, USER_ID, "Записи"));
        click.accept("Період");
        click.accept("За місяць");
        click.accept("Наступна →");
        click.accept("Період");
        click.accept("За сьогодні");
        var expectedLabels = sameDayEntries.reversed().stream()
                .map(entry -> TITLE + " · №" + entry.getId())
                .toList();

        assertEquals(expectedLabels, buttons.stream().limit(5)
                .map(MessageGateway.Button::text).toList());

        click.accept("Наступна →");
        click.accept("← Попередня");
        click.accept("Наступна →");
        click.accept("← Попередня");
        click.accept("Наступна →");

        org.mockito.Mockito.verify(gateway)
                .sendMenu(eq(USER_ID), anyString(), anyList());

        org.mockito.Mockito.verify(gateway, org.mockito.Mockito.times(10))
                .editMenu(eq(USER_ID), eq(101), anyString(), anyList());

        click.accept(TITLE);
        click.accept("⚙️ Дії");
        click.accept("✏️ Редагувати");
        click.accept("Змінити назву");
        menu.handleText(new IncomingMessage(USER_ID, USER_ID, "Нова назва"));

        var renamed = repository.findById(first.getId(), USER_ID).orElseThrow();
        assertEquals("Нова назва", renamed.getTitle());
        assertEquals(CONTENT, renamed.getContent());

        click.accept("⚙️ Дії");
        click.accept("✏️ Редагувати");
        click.accept("Змінити опис");
        String part = "абв".repeat(1500) + " ";
        menu.handleText(new IncomingMessage(USER_ID, USER_ID, part));
        menu.handleText(new IncomingMessage(USER_ID, USER_ID, "/продовження\n🙂"));
        assertEquals(CONTENT, repository.findById(first.getId(), USER_ID).orElseThrow().getContent());
        menu.handleText(new IncomingMessage(USER_ID, USER_ID, "Зберегти"));
        org.mockito.Mockito.verify(gateway).sendMenu(eq(USER_ID),
                org.mockito.ArgumentMatchers.contains("абв"), anyList());
        click.accept("Наступна →");

        assertEquals(part + "/продовження\n🙂",
                repository.findById(first.getId(), USER_ID).orElseThrow().getContent());
        assertFalse(repository.rename(first.getId(), OTHER_USER_ID, "Чуже"));
        assertFalse(repository.changeContent(first.getId(), OTHER_USER_ID, "Чуже"));

        click.accept("⚙️ Дії");
        click.accept("✏️ Редагувати");
        click.accept("Змінити опис");
        menu.handleText(new IncomingMessage(USER_ID, USER_ID, "Незбережений текст"));
        click.accept("Скасувати");
        click.accept("Відкинути чернетку");
        assertEquals(part + "/продовження\n🙂", repository.findById(first.getId(), USER_ID).orElseThrow().getContent());
        click.accept("⚙️ Дії");
        click.accept("🗑 Видалити запис");
        String stale = buttons.getLast().data();
        click.accept("Залишити запис");
        menu.callback(USER_ID, USER_ID, source.get(), TITLE, "old", stale);
        assertTrue(repository.findById(first.getId(), USER_ID).isPresent());

        click.accept("⚙️ Дії");
        click.accept("🗑 Видалити запис");
        click.accept("Видалити назавжди");
        assertTrue(repository.findById(first.getId(), USER_ID).isEmpty());
        assertEquals(expectedLabels, buttons.stream().limit(5)
                .map(MessageGateway.Button::text).toList());

        var add = new com.diary.bot.command.NewEntryCommand(menu);
        var router = new com.diary.bot.routing.CommandRouter(List.of(add), gateway);
        router.route(new IncomingMessage(USER_ID, USER_ID, "Додати запис"));
        menu.handleText(new IncomingMessage(USER_ID, USER_ID, "Довгий запис"));
        String a = "і".repeat(4096);
        String b = " пробіл\n" + "🙂".repeat(2100);
        menu.handleText(new IncomingMessage(USER_ID, USER_ID, a));
        assertFalse(menu.handleText(new IncomingMessage(OTHER_USER_ID, OTHER_USER_ID, "чужий текст")));
        menu.handleText(new IncomingMessage(USER_ID, USER_ID, b));
        menu.handleText(new IncomingMessage(USER_ID, USER_ID, "Записи"));
        String saveKey = buttons.getFirst().data();
        menu.handleText(new IncomingMessage(USER_ID, USER_ID, "Зберегти"));
        menu.callback(USER_ID, USER_ID, source.get(), TITLE, "repeat", saveKey);
        var added = service.findAllByUserId(USER_ID).stream()
                .filter(e -> e.getTitle().equals("Довгий запис")).toList();
        assertEquals(1, added.size());
        assertEquals(a + b + " Записи", added.getFirst().getContent());
        assertFalse(menu.handleText(new IncomingMessage(USER_ID, USER_ID, "Зберегти")));
    }
}
