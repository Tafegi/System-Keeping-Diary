package com.diary.bot.command;

import com.diary.bot.entry.EntryMenu;
import com.diary.bot.routing.IncomingMessage;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * Фіксує розбір {@code /new} і передавання початкових даних у сценарій чернетки.
 */
class NewEntryCommandTest {
    private final EntryMenu menu = mock(EntryMenu.class);
    private final NewEntryCommand command = new NewEntryCommand(menu);

    /**
     * Надсилає команду без аргументів і перевіряє запуск введення без назви та першого фрагмента.
     */
    @Test
    void opensTitlePromptForBareCommand() {
        var message = new IncomingMessage(1, 10, "/new");
        command.execute(message);
        verify(menu).startCreation(message, null, "");
    }

    /**
     * Надсилає назву й перший фрагмент в одному повідомленні. Перевіряє збереження переносу та кінцевих
     * пробілів у фрагменті.
     */
    @Test
    void preservesFirstFragmentIncludingTrailingWhitespace() {
        var message = new IncomingMessage(1, 10, "/new@DiaryBot Назва\n Один\nДва  ");
        command.execute(message);
        verify(menu).startCreation(message, "Назва", " Один\nДва  ");
    }
}
