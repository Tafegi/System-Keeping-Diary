package com.diary.bot.command;

import com.diary.bot.routing.IncomingMessage;
import com.diary.bot.ui.ChatUi;

/**
 * Обробляє команду {@code /start}.
 *
 * <p>Показує головне меню: «Додати запис» запускає введення заголовка й тексту,
 * «Останні» показує найновіші записи, а «Папки» відкриває список папок щоденника.
 */
public class StartCommand implements BotCommand {

    private static final String NAME = "/start";
    private static final String WELCOME_MESSAGE = """
    Привіт! Це твій щоденник у Telegram.
    Записуй думки, ідеї та підсумки дня.
    Щоб почати, натисни «✍️ Додати запис».""";

    private final ChatUi ui;

    /**
     * Створює команду привітання користувача.
     *
     * @param ui засіб надсилання привітання в чат
     */
    public StartCommand(ChatUi ui) {
        this.ui = ui;
    }

    /** @return назва команди {@code /start} */
    @Override
    public String name() {
        return NAME;
    }

    /**
     * Надсилає привітання з підказкою та головною клавіатурою.
     *
     * @param message повідомлення, з якого береться ідентифікатор чату
     */
    @Override
    public void execute(IncomingMessage message) {
        ui.home(message.chatId(), WELCOME_MESSAGE);
    }
}