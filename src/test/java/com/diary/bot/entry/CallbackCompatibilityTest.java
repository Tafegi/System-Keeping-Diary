package com.diary.bot.entry;

import com.diary.bot.routing.IncomingMessage;
import com.diary.bot.ui.MessageGateway;
import com.diary.service.EntryService;
import org.junit.jupiter.api.Test;
import java.util.Arrays;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Наскрізно перевіряє сумісність кнопок: передає старі протокольні рядки справжньому меню та
 * спостерігає за результатом через тестовий чат.
 */
class CallbackCompatibilityTest {
    private final EntryService service = mock(EntryService.class);
    private final OpenedCardsTest.Chat chat = new OpenedCardsTest.Chat();
    private final EntryMenu menu = new EntryMenu(service, chat);

    /**
     * Імітує натискання з конкретного повідомлення й відправника; відповідь меню записується в тестовому
     * чаті.
     *
     * @param owner ідентифікатор користувача, який імітує натискання
     * @param source ID повідомлення-джерела у тестовому чаті
     * @param data тестові callback-дані для передавання обробнику
     */
    private void tap(long owner, int source, String data) {
        menu.callback(owner, 9, source, "", "tap", data);
    }

    /**
     * Подає непідтримувані, пошкоджені та застарілі дані кнопок. Розрізняє тихе ігнорування, повідомлення
     * про некоректне число, недоступний запис і вже згорнуту картку.
     */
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

    /**
     * Починає чернетку й перевіряє точні діючі ключі підказки та діалогу виходу. Натискання зі
     * стороннього повідомлення не завершує введення, а продовження прибирає підтвердження без закриття
     * підказки.
     */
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

    /**
     * Читає сирі callback-дані кнопок повідомлення в порядку відображення, без перетворення на підписи.
     *
     * @param id ID тестового екрана з потрібними кнопками
     * @return дані inline-кнопок у порядку показу
     */
    private List<String> dataAt(int id) {
        return chat.screens.get(id).buttons().stream().map(MessageGateway.Button::data).toList();
    }
}
