package com.diary.bot.command;

import com.diary.bot.EntryMenu;
import com.diary.bot.IncomingMessage;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class NewEntryCommandTest {
    private final EntryMenu menu = mock(EntryMenu.class);
    private final NewEntryCommand command = new NewEntryCommand(menu);

    @Test
    void opensTitlePromptForBareCommand() {
        var message = new IncomingMessage(1, 10, "/new");
        command.execute(message);
        verify(menu).startCreation(message, null, "");
    }

    @Test
    void preservesFirstFragmentIncludingTrailingWhitespace() {
        var message = new IncomingMessage(1, 10, "/new@DiaryBot Назва\n Один\nДва  ");
        command.execute(message);
        verify(menu).startCreation(message, "Назва", " Один\nДва  ");
    }
}
