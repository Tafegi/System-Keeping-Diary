package com.diary.bot;

import com.diary.bot.command.BotCommand;
import com.diary.repository.RepositoryException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import static org.mockito.Mockito.times;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CommandRouterTest {

    private static final long USER_ID = 1L;
    private static final long CHAT_ID = 100L;
    private static final String NEW_NAME = "/new";
    private static final String LIST_NAME = "/list";
    static final String UNKNOWN_COMMAND_MESSAGE = "Невідома команда. Напишіть /start";
    static final String GENERIC_ERROR_MESSAGE = "Сталася помилка, спробуйте пізніше";

    @Mock
    private BotCommand newCommand;
    @Mock
    private BotCommand listCommand;
    @Mock
    private MessageGateway gateway;

    private CommandRouter router;

    @BeforeEach
    void setUp() {
        when(newCommand.name()).thenReturn(NEW_NAME);
        when(listCommand.name()).thenReturn(LIST_NAME);
        router = new CommandRouter(List.of(newCommand, listCommand), gateway);
    }

    private IncomingMessage message(String text) {
        return new IncomingMessage(USER_ID, CHAT_ID, text);
    }


    @Test
    void route_knownCommand_executesOnlyThatCommand() {
        IncomingMessage message = message("/list");

        router.route(message);

        verify(listCommand).execute(message);
        verify(newCommand, never()).execute(any());
    }

    @Test
    void route_commandWithBotName_executesCommand() {
        IncomingMessage message = message("/list@MyBot");

        router.route(message);

        verify(listCommand).execute(message);
    }

    @Test
    void route_unknownCommand_sendsHintAndExecutesNothing() {
        router.route(message("/foo"));

        verify(gateway).sendText(CHAT_ID, UNKNOWN_COMMAND_MESSAGE);
        verify(newCommand, never()).execute(any());
        verify(listCommand, never()).execute(any());
    }

    @Test
    void route_plainText_sendsHint() {
        router.route(message("привіт"));

        verify(gateway).sendText(CHAT_ID, UNKNOWN_COMMAND_MESSAGE);
    }


    @Test
    void route_commandRejectsInput_userSeesTheReason() {
        IncomingMessage message = message("/new щось");
        String reason = "Заголовок надто довгий";
        doThrow(new IllegalArgumentException(reason)).when(newCommand).execute(message);

        router.route(message);

        verify(gateway).sendText(CHAT_ID, reason);
    }

    @Test
    void route_repositoryFails_userSeesGenericMessageWithoutDetails() {
        IncomingMessage message = message("/list");
        doThrow(new RepositoryException("connection refused")).when(listCommand).execute(message);

        router.route(message);

        verify(gateway).sendText(CHAT_ID, GENERIC_ERROR_MESSAGE);
        verifyNoMoreInteractions(gateway);
    }

    @Test
    void route_unexpectedError_doesNotCrashAndSendsGenericMessage() {
        IncomingMessage message = message("/list");
        doThrow(new IllegalStateException("boom")).when(listCommand).execute(message);

        assertDoesNotThrow(() -> router.route(message));

        verify(gateway).sendText(CHAT_ID, GENERIC_ERROR_MESSAGE);
    }


    @Test
    void route_createButton_collectsTitleAndTextFromTheSameUser() {
        router.route(message("Створити запис"));
        router.route(new IncomingMessage(2L, 200L, "Чужий заголовок"));
        router.route(message("Заголовок"));

        verify(gateway).sendText(CHAT_ID, "Введи заголовок запису.");
        verify(gateway).sendText(CHAT_ID, "Тепер введи текст запису.");
        verify(newCommand, never()).execute(any());

        router.route(message("Перший рядок\nДругий рядок"));
        router.route(message("Повторне повідомлення"));

        verify(newCommand).execute(
                message("/new Заголовок\nПерший рядок\nДругий рядок")
        );
        verify(gateway).sendText(CHAT_ID, UNKNOWN_COMMAND_MESSAGE);
    }

    @Test
    void route_invalidTitleAndBlankText_keepTheCurrentStep() {
        router.route(message("Створити запис"));
        router.route(message("а".repeat(101)));
        router.route(message("Два\nрядки"));
        router.route(message("   "));

        verify(gateway, times(3))
                .sendText(CHAT_ID, "Введи заголовок в один рядок, до 100 символів.");

        router.route(message("Заголовок"));
        router.route(message("   "));

        verify(newCommand, never()).execute(any());
        verify(gateway).sendText(CHAT_ID, "Текст запису порожній. Надішли його ще раз.");

        router.route(message("Текст"));

        verify(newCommand).execute(message("/new Заголовок\nТекст"));
    }

    @Test
    void route_listButton_cancelsPendingEntry() {
        router.route(message("Створити запис"));
        router.route(message("Заголовок"));

        IncomingMessage list = message("Мої записи");
        router.route(list);
        router.route(message("Текст"));

        verify(listCommand).execute(list);
        verify(newCommand, never()).execute(any());
    }
}