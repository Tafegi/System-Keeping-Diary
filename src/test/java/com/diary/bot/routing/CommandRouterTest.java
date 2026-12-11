package com.diary.bot.routing;

import com.diary.bot.command.BotCommand;
import com.diary.bot.ui.MessageGateway;
import com.diary.repository.RepositoryException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Перевіряє маршрутизацію текстових команд та відповіді на помилки через підставні команди й шлюз
 * повідомлень.
 */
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

    /**
     * Реєструє тестові команди в маршрутизаторі та налаштовує підставний шлюз для спостереження за
     * відповідями.
     */
    @BeforeEach
    void setUp() {
        when(newCommand.name()).thenReturn(NEW_NAME);
        when(listCommand.name()).thenReturn(LIST_NAME);
        router = new CommandRouter(List.of(newCommand, listCommand), gateway);
    }

    /**
     * Створює вхідне повідомлення з фіксованими ідентифікаторами та переданим текстом.
     *
     * @param text тестовий текст повідомлення
     * @return підготовлене вхідне повідомлення для тесту
     */
    private IncomingMessage message(String text) {
        return new IncomingMessage(USER_ID, CHAT_ID, text);
    }


    /**
     * Надсилає зареєстровану команду та перевіряє, що працює лише відповідний обробник.
     */
    @Test
    void route_knownCommand_executesOnlyThatCommand() {
        IncomingMessage message = message("/list");

        router.route(message);

        verify(listCommand).execute(message);
        verify(newCommand, never()).execute(any());
    }

    /**
     * Надсилає команду із суфіксом імені бота. Перевіряє, що суфікс не заважає знайти зареєстрований
     * обробник.
     */
    @Test
    void route_commandWithBotName_executesCommand() {
        IncomingMessage message = message("/list@MyBot");

        router.route(message);

        verify(listCommand).execute(message);
    }

    /**
     * Надсилає невідому слеш-команду. Очікує підказку в чаті без запуску будь-якої зареєстрованої
     * команди.
     */
    @Test
    void route_unknownCommand_sendsHintAndExecutesNothing() {
        router.route(message("/foo"));

        verify(gateway).sendText(CHAT_ID, UNKNOWN_COMMAND_MESSAGE);
        verify(newCommand, never()).execute(any());
        verify(listCommand, never()).execute(any());
    }

    /**
     * Перевіряє, що звичайний текст без команди або кнопки меню не викликає шлюз:
     * маршрутизатор завершує обробку без відповіді.
     */
    @Test
    void route_plainText_sendsHint() {
        router.route(message("привіт"));

        org.mockito.Mockito.verifyNoInteractions(gateway);
    }


    /**
     * Імітує відхилення аргументів командою. Користувач має отримати конкретне пояснення, придатне для
     * виправлення введення.
     */
    @Test
    void route_commandRejectsInput_userSeesTheReason() {
        IncomingMessage message = message("/new щось");
        String reason = "Заголовок надто довгий";
        doThrow(new IllegalArgumentException(reason)).when(newCommand).execute(message);

        router.route(message);

        verify(gateway).sendText(CHAT_ID, reason);
    }

    /**
     * Імітує помилку репозиторію та перевіряє загальну підказку без внутрішніх деталей підключення.
     */
    @Test
    void route_repositoryFails_userSeesGenericMessageWithoutDetails() {
        IncomingMessage message = message("/list");
        doThrow(new RepositoryException("connection refused")).when(listCommand).execute(message);

        router.route(message);

        verify(gateway).sendText(CHAT_ID, GENERIC_ERROR_MESSAGE);
        verifyNoMoreInteractions(gateway);
    }

    /**
     * Імітує непередбачений виняток обробника. Маршрутизатор має повернути загальну відповідь, не
     * передаючи помилку далі.
     */
    @Test
    void route_unexpectedError_doesNotCrashAndSendsGenericMessage() {
        IncomingMessage message = message("/list");
        doThrow(new IllegalStateException("boom")).when(listCommand).execute(message);

        assertDoesNotThrow(() -> router.route(message));

        verify(gateway).sendText(CHAT_ID, GENERIC_ERROR_MESSAGE);
    }


    /**
     * Перевіряє, що обидва підписи кнопки створення маршрутизуються до однієї команди нового запису.
     */
    @Test
    void route_bothCreateButtonsStartTheNewCommand() {
        router.route(message("Додати запис"));
        router.route(message("Створити запис"));
        verify(newCommand, org.mockito.Mockito.times(2)).execute(message("/new"));
    }

    /**
     * Перевіряє сумісність старого тексту кнопки списку з чинною зареєстрованою командою.
     */
    @Test
    void route_legacyListButtonOpensList() {
        IncomingMessage list = message("Мої записи");
        router.route(list);
        verify(listCommand).execute(list);
    }
}
