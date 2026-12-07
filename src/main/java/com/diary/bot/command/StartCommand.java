package com.diary.bot.command;

import com.diary.bot.IncomingMessage;
import com.diary.bot.MessageGateway;

/**
 * Обробляє команду {@code /start}.
 *
 * <p>Надсилає в чат привітання та коротку інструкцію для двох дій щоденника:
 * створення запису через {@code /new} і перегляду записів через {@code /list}.
 * Додає кнопки «Створити запис» і «Мої записи».
 */
public class StartCommand implements BotCommand {

    private static final String NAME = "/start";
    private static final String WELCOME_MESSAGE = """
        Привіт! Я щоденник.
        «Створити запис» — введи заголовок і текст окремими повідомленнями.
        «Мої записи» — переглянь збережені записи.""";

    private final MessageGateway gateway;

    /**
     * Створює команду привітання користувача.
     *
     * @param gateway засіб надсилання привітання в чат
     */
    public StartCommand(MessageGateway gateway) {
        this.gateway = gateway;
    }

    /** @return назва команди {@code /start} */
    @Override
    public String name() {
        return NAME;
    }

    /**
     * Надсилає привітання з підказкою та двома кнопками.
     *
     * @param message повідомлення, з якого береться ідентифікатор чату
     */
    @Override
    public void execute(IncomingMessage message) {
        gateway.sendTextWithButtons(
                message.chatId(),
                WELCOME_MESSAGE,
                NewEntryCommand.BUTTON_TEXT,
                ListCommand.BUTTON_TEXT
        );
    }
}