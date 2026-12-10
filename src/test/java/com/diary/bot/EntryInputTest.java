package com.diary.bot;

import com.diary.bot.command.EditEntryCommand;
import com.diary.domain.DiaryEntry;
import com.diary.repository.RepositoryException;
import com.diary.service.EntryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class EntryInputTest {
    private final EntryService service = mock(EntryService.class);
    private final MessageGateway gateway = mock(MessageGateway.class, CALLS_REAL_METHODS);
    private final EntryMenu menu = new EntryMenu(service, gateway);
    private final DiaryEntry entry = new DiaryEntry.Builder().id(10).userId(1)
            .title("Назва").content("Опис").date(LocalDate.of(2026, 12, 8)).build();
    private List<MessageGateway.Button> buttons;

    @BeforeEach
    void recordScreen() {
        when(gateway.sendMenu(eq(7L), anyString(), anyList())).thenAnswer(call -> {
            buttons = call.getArgument(2);
            return 21;
        });
        doAnswer(call -> {
            buttons = call.getArgument(2);
            return null;
        }).when(gateway).editButtons(eq(7L), eq(21), anyList());
        when(gateway.editMenu(eq(7L), eq(21), anyString(), anyList())).thenAnswer(call -> {
            buttons = call.getArgument(3);
            return 21;
        });
    }

    private IncomingMessage message(String text) {
        return new IncomingMessage(1, 7, text);
    }

    private String key(String label) {
        return buttons.stream().filter(b -> b.text().equals(label)).findFirst().orElseThrow().data();
    }

    private void press(String data) {
        menu.callback(1, 7, 21, "Назва\nОпис", "tap", data);
    }

    @Test
    void titlePromptSurvivesCorrectionsAndAllDraftMessagesAreRemovedOnCancel() {
        when(gateway.sendKeyboard(7, "Введи назву запису.\nМісце збереження: 📥 Без папки", ChatUi.SAVE, ChatUi.CANCEL)).thenReturn(50);
        menu.startCreation(new IncomingMessage(1, 7, "/new", 100), null, "");
        menu.handleText(new IncomingMessage(1, 7, "а".repeat(101), 101));
        menu.handleText(new IncomingMessage(1, 7, "Назва", 102));
        menu.handleText(new IncomingMessage(1, 7, "Один", 103));
        menu.handleText(new IncomingMessage(1, 7, "два", 104));
        verify(gateway).hideMessage(7, 50);
        menu.handleText(new IncomingMessage(1, 7, ChatUi.CANCEL, 105));
        verify(gateway, never()).hideMessage(7, 102);
        press(key("Відкинути чернетку"));
        for (int id : List.of(50, 100, 101, 102, 103, 104, 105)) {
            verify(gateway).hideMessage(7, id);
        }
        verifyNoInteractions(service);
    }

    @Test
    void retryAfterRepositoryFailureKeepsAllPartsAndCommitsOnce() {
        menu.startCreation(message("/new"), null, "");
        menu.handleText(message("Назва"));
        menu.handleText(new IncomingMessage(1, 7, "а", 101));
        menu.handleText(message("б"));
        verify(gateway).editMenu(eq(7L), eq(21), contains("Отримано частин: 2"), anyList());
        when(service.createEntry(1, "Назва", "а б"))
                .thenThrow(new RepositoryException("offline")).thenReturn(entry);
        menu.handleText(message("Зберегти"));
        press(key(ChatUi.SAVE));
        assertFalse(menu.handleText(message("Зберегти")));
        verify(gateway, times(1)).hideMessage(7, 101);
        verify(service, times(2)).createEntry(1, "Назва", "а б");
        verify(gateway).sendMenu(eq(7L), startsWith("Назва\n"), anyList());
    }

    @Test
    void invalidTitleAndEmptyBodyCanBeCorrectedInPlace() {
        menu.startCreation(message("/new"), null, "");
        menu.handleText(message("а".repeat(101)));
        menu.handleText(message("  Назва  "));
        menu.handleText(message("Зберегти"));
        verifyNoInteractions(service);
        verify(gateway, never()).editButtons(anyLong(), anyInt(), anyList());
        verify(gateway).editMenu(eq(7L), eq(21), contains("Опис порожній"), anyList());
        menu.handleText(message("Опис"));
        when(service.createEntry(1, "Назва", "Опис")).thenReturn(entry);
        menu.handleText(message("Зберегти"));
        verify(service).createEntry(1, "Назва", "Опис");
        verify(gateway).sendMenu(eq(7L), startsWith("Назва\n"), anyList());
    }

    @Test
    void cancellationDiscardsTheWholeDraftAndDisablesOldSave() {
        menu.startCreation(message("/new"), "Назва", "Перша ");
        menu.handleText(message("друга"));
        menu.handleText(message("Скасувати"));
        press(key("Відкинути чернетку"));
        assertFalse(menu.handleText(message("Зберегти")));
        verifyNoInteractions(service);
        assertFalse(menu.handleText(message("сторонній текст")));
    }

    @Test
    void editCommandCollectsRemainingFragmentsBeforeUpdating() {
        when(service.findById(10, 1)).thenReturn(Optional.of(entry));
        when(service.updateEntry(10, 1, "Назва", "Один  два")).thenReturn(true);
        new EditEntryCommand(menu).execute(message("/edit 10 Назва\nОдин "));
        menu.handleText(message(" два"));
        verify(service, never()).updateEntry(anyLong(), anyLong(), anyString(), anyString());
        menu.handleText(message("Зберегти"));
        verify(service).updateEntry(10, 1, "Назва", "Один  два");
    }
}
