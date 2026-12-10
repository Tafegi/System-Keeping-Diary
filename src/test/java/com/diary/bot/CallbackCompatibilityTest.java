package com.diary.bot;

import com.diary.service.EntryService;
import org.junit.jupiter.api.Test;
import java.util.Arrays;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CallbackCompatibilityTest {
    private final EntryService service = mock(EntryService.class);
    private final OpenedCardsTest.Chat chat = new OpenedCardsTest.Chat();
    private final EntryMenu menu = new EntryMenu(service, chat);

    private void tap(long owner, int source, String data) {
        menu.callback(owner, 9, source, "", "tap", data);
    }

    @Test
    void ignoredAndMalformedCardsKeepDistinctAnswers() {
        for (String data : Arrays.asList(null, "", "unknown", "card:1:0", "card:0:0:view",
                "card:1:-1:view", "card:1:0:view:", "draft:obsolete")) {
            tap(9, 1, data);
            assertNull(chat.toast);
        }
        for (String number : List.of("bad", "9223372036854775808")) {
            tap(9, 1, "card:" + number + ":0:view");
            assertEquals("For input string: \"" + number + "\"", chat.toast);
        }
        verifyNoInteractions(service);
        tap(8, 1, "card:+001:00:obsolete");
        verify(service).findById(1, 8);
        assertEquals("Запис уже недоступний.", chat.toast);
        tap(9, 1, "collapse");
        assertEquals("Цю розгорнуту картку вже закрито.", chat.toast);
    }

    @Test
    void draftButtonsKeepPayloadsAndOnlyRespondAtTheirSource() {
        menu.startCreation(new IncomingMessage(9, 9, "/new"), "Назва", "Опис");
        int prompt = chat.sequence;
        assertEquals(List.of("draft:save", "draft:cancel"), dataAt(prompt));
        tap(9, prompt + 1, "draft:cancel");
        tap(8, prompt, "draft:cancel");
        assertEquals(prompt, chat.sequence);
        tap(9, prompt, "draft:cancel");
        int confirmation = chat.sequence;
        assertEquals(List.of("continue", "discard"), dataAt(confirmation));
        tap(9, confirmation, "obsolete");
        assertFalse(chat.screens.containsKey(confirmation));
        assertTrue(chat.screens.containsKey(prompt));
        verifyNoInteractions(service);
    }

    private List<String> dataAt(int id) {
        return chat.screens.get(id).buttons().stream().map(MessageGateway.Button::data).toList();
    }
}
