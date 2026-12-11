package com.diary.bot.command;

import com.diary.bot.routing.IncomingMessage;
import com.diary.bot.entry.EntryMenu;
import com.diary.bot.ui.MessageGateway;
import com.diary.service.EntryService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Перевіряє текстові команди зміни й видалення записів окремо від ручних дій у Telegram.
 */
class EntryManagementCommandTest {

    private final EntryService service = mock(EntryService.class);
    private final MessageGateway gateway = mock(MessageGateway.class);

    /**
     * Надсилає запити видалення без підтвердження, з неправильним словом і з правильним {@code confirm}.
     * Лише останній випадок викликає сервіс з ID відправника й надсилає відповідь у чат.
     */
    @Test
    void delete_requiresConfirmation() {
        DeleteEntryCommand command = new DeleteEntryCommand(service, gateway);

        command.execute(new IncomingMessage(7, 70, "/delete 12"));
        assertThrows(IllegalArgumentException.class,
                () -> command.execute(new IncomingMessage(7, 70, "/delete 12 yes")));
        verifyNoInteractions(service);

        when(service.deleteEntry(12, 7)).thenReturn(true);
        command.execute(new IncomingMessage(7, 70, "/delete 12 confirm"));

        verify(service).deleteEntry(12, 7);
        verify(gateway).sendText(70, "Запис видалено.");
    }

    /**
     * Передає команді новий заголовок і багаторядковий текст. Перевіряє, що переноси зберігаються, а
     * сценарій редагування починається для відправника.
     */
    @Test
    void edit_preservesMultilineContentAndUsesSenderId() {
        EntryMenu menu = mock(EntryMenu.class);
        EditEntryCommand command = new EditEntryCommand(menu);
        var message = new IncomingMessage(7, 70, "/edit 12 Назва\nОдин\nДва ");
        command.execute(message);
        verify(menu).startUpdate(message, 12, "Назва", "Один\nДва ");
    }
}
