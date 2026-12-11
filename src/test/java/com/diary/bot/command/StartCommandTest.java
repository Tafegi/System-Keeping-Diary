package com.diary.bot.command;

import com.diary.bot.folder.FolderMenu;
import java.util.List;
import com.diary.bot.routing.IncomingMessage;
import com.diary.bot.ui.MessageGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;

/**
 * Перевіряє команду запуску, привітання та адресацію головної клавіатури.
 */
@ExtendWith(MockitoExtension.class)
class StartCommandTest {

    private static final long USER_ID = 1L;
    private static final long CHAT_ID = 100L;
    private static final String WELCOME_MESSAGE = """
            Привіт! Я щоденник.
            «Додати запис» — введи заголовок і текст окремими повідомленнями.
            «Останні» — відкрий п’ять найновіших записів.
            «Папки» — відкрий папку або вибери «Усі записи».""";

    @Mock
    private MessageGateway gateway;

    private StartCommand command;

    /**
     * Підключає команду до підставного шлюзу, щоб перевіряти фактичні параметри надсилання.
     */
    @BeforeEach
    void setUp() {
        command = new StartCommand(new com.diary.bot.ui.ChatUi(gateway));
    }

    /**
     * Фіксує ім’я команди, за яким її реєструє маршрутизатор: {@code /start}.
     */
    @Test
    void name_isStart() {
        assertEquals("/start", command.name());
    }

    /**
     * Запускає команду в тестовому чаті. Перевіряє привітання та кнопки в тому самому чаті, звідки
     * надійшло повідомлення.
     */
    @Test
    void execute_sendsWelcomeMessageToTheSameChat() {
        command.execute(new IncomingMessage(USER_ID, CHAT_ID, "/start"));

        verify(gateway).sendKeyboardRows(
                CHAT_ID,
                WELCOME_MESSAGE,
                List.of(List.of(NewEntryCommand.BUTTON_TEXT), List.of("🕘 Останні", FolderMenu.BUTTON))
        );
    }
}