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

class JdbcFolderRepositoryTest {
    private static final long OWNER = 1L;
    private static final long OTHER = 2L;
    private static final LocalDate DATE = LocalDate.of(2026, 11, 18);

    private Connection schemaConnection;
    private JdbcFolderRepository folders;
    private JdbcEntryRepository entries;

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

    @AfterEach
    void closeDatabase() throws Exception {
        if (schemaConnection != null) {
            schemaConnection.close();
        }
    }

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
