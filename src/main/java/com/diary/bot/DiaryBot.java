package com.diary.bot;

import org.telegram.telegrambots.longpolling.util.LongPollingSingleThreadUpdateConsumer;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.message.Message;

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
        if (update.hasCallbackQuery()) {
            var query = update.getCallbackQuery();

            if (query.getFrom() != null
                    && query.getMessage() instanceof Message source
                    && source.getChat() != null
                    && source.getChat().isUserChat()) {
                menu.callback(
                        query.getFrom().getId(),
                        source.getChatId(), source.getMessageId(), source.getText(),
                        query.getId(),
                        query.getData()
                );
            }
            return;
        }

        Message message = update.getMessage();

        if (message == null || !message.hasText() || message.getFrom() == null
                || message.getChat() == null || !message.getChat().isUserChat()) {
            return;
        }

        IncomingMessage incoming = new IncomingMessage(
                message.getFrom().getId(),
                message.getChatId(),
                message.getText(), message.getMessageId()
        );

        if (router.isMainMenuAction(incoming)) {
            menu.navigate(incoming, () -> router.route(incoming));
            return;
        }

        if (!menu.handleText(incoming)) {
            router.route(incoming);
        }
    }
}
