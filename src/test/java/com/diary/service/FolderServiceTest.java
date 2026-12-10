package com.diary.service;

import com.diary.repository.FolderRepository;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FolderServiceTest {
    private final FolderRepository repository = mock(FolderRepository.class);
    private final FolderService service = new FolderService(repository);

    @Test
    void createAndRenameStripEdgesBeforeCheckingLength() {
        String name = "📁".repeat(32);
        String input = "\n " + name + " \t";
        when(repository.create(9, null, name)).thenReturn(12L);

        assertEquals(12L, service.create(9, null, input));
        service.rename(9, 12, input);
        verify(repository).create(9, null, name);
        verify(repository).rename(9, 12, name);
    }

    @Test
    void invalidNamesAreRejectedBeforeEitherRepositoryOperation() {
        for (String name : List.of("", " \n ", "📁".repeat(32) + "a", "a\nb", "a\tb",
                "a\u007fb", "a\u2028b", "a\u2029b")) {
            var createError = assertThrows(IllegalArgumentException.class,
                    () -> service.create(9, 5L, name));
            var renameError = assertThrows(IllegalArgumentException.class,
                    () -> service.rename(9, 12, name));
            assertEquals("Введи назву папки одним рядком до 64 символів.", createError.getMessage());
            assertEquals(createError.getMessage(), renameError.getMessage());
        }
        verifyNoInteractions(repository);
    }
}
