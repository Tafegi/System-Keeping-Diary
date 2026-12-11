package com.diary.repository;

import com.diary.domain.DiaryEntry;
import com.diary.domain.Folder.Item;
import com.diary.domain.Folder.Listing;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Інтеграційно перевіряє сторінки дерева папок та ізоляцію власників на справжній SQL-схемі в H2.
 */
class JdbcFolderRepositoryTest {
    private static final long OWNER = 1L;
    private static final long OTHER = 2L;
    private static final LocalDate DATE = LocalDate.of(2026, 11, 18);

    private Connection schemaConnection;
    private JdbcFolderRepository folders;
    private JdbcEntryRepository entries;

    /**
     * Створює окрему базу H2, застосовує схему й підключає обидва JDBC-репозиторії. Відкрите з’єднання
     * утримує базу в пам’яті протягом тесту.
     *
     * @throws Exception якщо JDBC-з’єднання або застосування тестової схеми завершилося помилкою
     */
    @BeforeEach
    void setUp() throws Exception {
        var database = new DatabaseConnection("jdbc:h2:mem:folders_" + UUID.randomUUID(), "sa", "");
        schemaConnection = database.getConnection();
        try (var schema = getClass().getResourceAsStream("/schema.sql");
             var statement = schemaConnection.createStatement()) {
            statement.execute(new String(schema.readAllBytes(), StandardCharsets.UTF_8));
        }
        folders = new JdbcFolderRepository(database);
        entries = new JdbcEntryRepository(database);
    }

    /**
     * Закриває з’єднання, яке утримувало ізольовану базу H2, якщо його вдалося відкрити.
     *
     * @throws Exception якщо тестове JDBC-з’єднання не вдалося закрити
     */
    @AfterEach
    void closeDatabase() throws Exception {
        if (schemaConnection != null) {
            schemaConnection.close();
        }
    }

    /**
     * Створює підпапку й запис; перевіряє розмежування сторінок з лімітом 1, порожній результат за кінцем
     * і вибірку нульової довжини.
     */
    @Test
    void page_mixedItemsKeepOrderAcrossBoundaryAndStopAtEnd() {
        long parent = folders.create(OWNER, null, "Батьківська");
        long child = folders.create(OWNER, parent, "Вкладена");
        DiaryEntry entry = addEntry(OWNER, parent, "Запис");

        assertEquals(List.of(new Item(child, "Вкладена", null)),
                folders.page(OWNER, parent, Listing.BOTH, 0, 1));
        assertEquals(List.of(new Item(entry.getId(), "Запис", DATE)),
                folders.page(OWNER, parent, Listing.BOTH, 1, 1));
        assertEquals(List.of(), folders.page(OWNER, parent, Listing.BOTH, 2, 1));
        assertEquals(List.of(), folders.page(OWNER, parent, Listing.BOTH, 0, 0));
    }

    /**
     * Заповнює дерево записами різних власників і на різних рівнях. Вибірка кореня має містити лише прямі
     * елементи власника, а чужа папка не відкриває вмісту.
     */
    @Test
    void page_returnsOnlyOwnersFoldersAndEntries() {
        long inbox = folders.create(OWNER, null, "Моя папка");
        DiaryEntry entry = addEntry(OWNER, null, "Мій запис");
        folders.create(OTHER, null, "Чужа папка");
        addEntry(OTHER, null, "Чужий запис");
        folders.create(OWNER, inbox, "Вкладена");
        addEntry(OWNER, inbox, "Вкладений запис");

        assertEquals(List.of(new Item(inbox, "Моя папка", null), new Item(entry.getId(), "Мій запис", DATE)),
                folders.page(OWNER, null, Listing.BOTH, 0, 10));
        assertEquals(List.of(), folders.page(OTHER, inbox, Listing.BOTH, 0, 10));
    }

    /**
     * Створює та зберігає запис із заданим власником, розташуванням, назвою та фіксованою датою.
     *
     * @param user ідентифікатор власника тестового запису
     * @param folder папка призначення або {@code null} для запису без папки
     * @param title тестова назва запису
     * @return підготовлений тестовий запис
     */
    private DiaryEntry addEntry(long user, Long folder, String title) {
        return entries.add(new DiaryEntry.Builder()
                .userId(user)
                .folderId(folder)
                .title(title)
                .content("Тестовий текст")
                .date(DATE)
                .createdAt(DATE.atStartOfDay())
                .build());
    }
}
