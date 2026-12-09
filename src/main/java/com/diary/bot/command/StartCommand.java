package com.diary.bot.command;

import com.diary.bot.IncomingMessage;
import com.diary.bot.ChatUi;
import com.diary.bot.EntryMenu;
/**
 * Обробляє команду {@code /start}.
 *
 * <p>Показує головне меню: «Додати запис» запускає введення заголовка й тексту,
 * а «Записи» відкриває першу сторінку останніх записів у {@link EntryMenu}.
 */
public class StartCommand implements BotCommand {

    private static final String NAME = "/start";
    private static final String WELCOME_MESSAGE = """
    Привіт! Я щоденник.
    «Додати запис» — введи заголовок і текст окремими повідомленнями.
    «Записи» — переглянь збережені записи.""";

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
     * Надсилає привітання з підказкою та двома кнопками.
     *
     * @param message повідомлення, з якого береться ідентифікатор чату
     */
    @Override
    public void execute(IncomingMessage message) {
        ui.home(message.chatId(), WELCOME_MESSAGE);
    }
}