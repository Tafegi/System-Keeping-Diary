package com.diary.bot.entry;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Перевіряє розбиття описів на сторінки та повідомлення без втрати пробілів, переносів чи частин
 * Unicode-символів.
 */
class CardTextTest {
    /**
     * Розбиває текст із переносами та словами. Перевіряє, що коректна межа абзацу має перевагу, а
     * розділювачі залишаються в початковому тексті.
     */
    @Test void prefersParagraphsThenWholeWordsAndKeepsAllSeparators() {
        String first = "аб ".repeat(420) + "\r\n";
        String text = first + "слово ".repeat(900) + "кінець";
        var page = CardText.pageAt(text, 0);
        assertEquals(first.length(), page.end());
        StringBuilder joined = new StringBuilder();
        int count = page.total();
        for (int i = 1; i <= count; i++) {
            assertEquals(i, page.number());
            joined.append(text, page.start(), page.end());
            if (i == count) break;
            int end = page.end();
            assertTrue(Character.isWhitespace(text.charAt(end - 1)) || Character.isWhitespace(text.charAt(end)));
            var next = CardText.pageAt(text, end);
            assertEquals(page.start(), next.previous());
            page = next;
        }
        assertEquals(text, joined.toString());
    }

    /**
     * Перевіряє дуже довге слово та емодзі на межі ліміту. Частини мають вкладатися в бюджет і
     * з’єднуватися назад без пошкодження символів.
     */
    @Test void oversizedWordsAndEmojiSplitWithinBudgetOnAValidBoundary() {
        String text = "🙂".repeat(4200);
        var page = CardText.pageAt(text, 3611);
        assertEquals(2, page.number());
        assertEquals(3, page.total());
        assertEquals(3600, page.start());
        assertEquals(0, page.previous());
        assertEquals(4094, CardText.chunkEnd(text, 0, 4095));
    }
}
