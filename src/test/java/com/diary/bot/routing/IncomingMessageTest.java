package com.diary.bot.routing;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Фіксує дані вхідного повідомлення, розбір слеш-команди та збереження важливих пробілів і переносів
 * в аргументах.
 */
class IncomingMessageTest {

    private static final long USER_ID = 1L;
    private static final long CHAT_ID = 100L;

    /**
     * Створює повідомлення з переданим текстом і фіксованими ID автора та чату.
     *
     * @param text тестовий текст повідомлення
     * @return підготовлене вхідне повідомлення для тесту
     */
    private IncomingMessage message(String text) {
        return new IncomingMessage(USER_ID, CHAT_ID, text);
    }

    /**
     * Перевіряє, що модель повертає передані ID автора й чату та незмінений текст повідомлення.
     */
    @Test
    void record_keepsAllFields() {
        IncomingMessage message = message("/list");

        assertEquals(USER_ID, message.userId());
        assertEquals(CHAT_ID, message.chatId());
        assertEquals("/list", message.text());
    }


    /**
     * Для параметризованих прикладів звичайного повідомлення перевіряє порожній результат розбору
     * команди.
     *
     * @param text приклад повідомлення без слеш-команди на початку
     */
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\n", "привіт", "hello /list"})
    void command_notACommand_returnsEmptyString(String text) {
        assertEquals("", message(text).command());
    }

    /**
     * Для кожного варіанта перевіряє, що команда складається з першого слова у нижньому регістрі без
     * суфікса імені бота.
     *
     * @param text тестовий варіант слеш-команди, іноді з аргументами та іменем бота
     * @param expected очікуване нормалізоване ім’я команди
     */
    @ParameterizedTest
    @CsvSource({
            "/list, /list",
            "'/new Заголовок', /new",
            "'/new@MyBot Заголовок', /new",
            "/list@MyBot, /list",
            "/LIST, /list"
    })
    void command_returnsLowercaseFirstWordWithoutBotName(String text, String expected) {
        assertEquals(expected, message(text).command());
    }

    /**
     * Передає перенос одразу після імені команди. Він має розділяти команду та аргументи так само, як
     * пробіл.
     */
    @Test
    void command_lineBreakRightAfterCommand_actsAsSeparator() {
        assertEquals("/new", message("/new\nЗаголовок").command());
    }

    /**
     * Оточує команду пробілами й перевіряє, що вони не входять у її ім’я.
     */
    @Test
    void command_surroundingSpaces_areIgnored() {
        assertEquals("/list", message("  /list  ").command());
    }


    /**
     * Для параметризованих команд без змістовних аргументів перевіряє порожній рядок, а не умовний
     * аргумент із пропусків.
     *
     * @param text приклад повідомлення без змістовних аргументів
     */
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "привіт", "/list", "/list   ", "/new@MyBot"})
    void arguments_noArguments_returnsEmptyString(String text) {
        assertEquals("", message(text).arguments());
    }

    /**
     * Передає команду з кількома пробілами до та після аргумента. Очікує текст без зовнішніх пропусків.
     */
    @Test
    void arguments_returnsTextAfterCommandWithoutSurroundingSpaces() {
        assertEquals("Заголовок", message("/new   Заголовок  ").arguments());
    }

    /**
     * Передає багаторядковий заголовок і опис. Внутрішні переноси аргументів не повинні зникнути.
     */
    @Test
    void arguments_keepsLineBreaksInside() {
        assertEquals("Заголовок\nТекст\nще рядок",
                message("/new Заголовок\nТекст\nще рядок").arguments());
    }

    /**
     * Відокремлює аргумент від команди форми {@code /new@MyBot}; ім’я бота не належить аргументам.
     */
    @Test
    void arguments_commandWithBotName_skipsBotName() {
        assertEquals("Заголовок", message("/new@MyBot Заголовок").arguments());
    }

    /**
     * Перевіряє, що перший перенос після команди є роздільником і не входить до аргументів.
     */
    @Test
    void arguments_lineBreakRightAfterCommand_isNotPartOfArguments() {
        assertEquals("Заголовок", message("/new\nЗаголовок").arguments());
    }
}