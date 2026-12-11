package com.diary.bot.telegram;

import com.diary.bot.routing.CommandRouter;
import com.diary.bot.entry.EntryMenu;

import org.telegram.telegrambots.longpolling.util.LongPollingSingleThreadUpdateConsumer;
import org.telegram.telegrambots.meta.api.objects.Update;


/** Приймає текст і натискання кнопок у приватних чатах. */
public class DiaryBot implements LongPollingSingleThreadUpdateConsumer {

    private final CommandRouter router;
    private final EntryMenu menu;

    /**
     * Підключає обробники команд та чернеток.
     *
     * @param router маршрутизатор команд
     * @param menu обробник чернеток і кнопок під повідомленнями
     */
    public DiaryBot(CommandRouter router, EntryMenu menu) {
        this.router = router;
        this.menu = menu;
    }

    /**
     * Обробляє текст або натискання в приватному чаті; навігація має пріоритет над чернеткою.
     *
     * @param update оновлення Telegram
     */
    @Override
    public void consume(Update update) {
        switch (TelegramUpdateMapper.map(update)) {
            case TelegramUpdateMapper.Text(var message) -> router.handleText(message, menu);
            case TelegramUpdateMapper.Callback(var user, var chat, var source, var text, var id, var data) ->
                    menu.callback(user, chat, source, text, id, data);
            case null -> { }
        }
    }
}
