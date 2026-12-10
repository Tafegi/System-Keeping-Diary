package com.diary.bot.telegram;

import com.diary.bot.IncomingMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.message.Message;

final class TelegramUpdateMapper {
    sealed interface Event {}
    record Text(IncomingMessage message) implements Event {}
    record Callback(long userId, long chatId, int sourceId, String sourceText,
                    String callbackId, String data) implements Event {}

    private TelegramUpdateMapper() {}

    /** Повертає null для оновлень, які бот ігнорує. */
    static Event map(Update update) {
        if (update.hasCallbackQuery()) {
            var query = update.getCallbackQuery();
            if (query.getFrom() == null || !(query.getMessage() instanceof Message source)
                    || !isPrivate(source)) {
                return null;
            }
            return new Callback(query.getFrom().getId(), source.getChatId(), source.getMessageId(),
                    source.getText(), query.getId(), query.getData());
        }

        var message = update.getMessage();
        if (message == null || !message.hasText() || message.getFrom() == null || !isPrivate(message)) {
            return null;
        }
        return new Text(new IncomingMessage(message.getFrom().getId(), message.getChatId(),
                message.getText(), message.getMessageId()));
    }

    private static boolean isPrivate(Message message) {
        return message.getChat() != null && message.getChat().isUserChat();
    }
}
