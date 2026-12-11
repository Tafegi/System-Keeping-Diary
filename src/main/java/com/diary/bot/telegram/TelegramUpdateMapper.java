package com.diary.bot.telegram;

import com.diary.bot.routing.IncomingMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.message.Message;

/**
 * Перетворює оновлення Telegram на внутрішні події. Підтримує текст і натискання кнопок у приватному
 * чаті.
 */
final class TelegramUpdateMapper {
    /**
     * Спільний тип події, яку розуміє бот після фільтрації оновлення Telegram.
     */
    sealed interface Event {}
    /**
     * Текстова подія, готова до передавання маршрутизатору.
     *
     * @param message текст, ідентифікатори відправника, чату й повідомлення
     */
    record Text(IncomingMessage message) implements Event {}
    /**
     * Натискання inline-кнопки з даними автора та повідомлення-джерела.
     *
     * @param userId ідентифікатор того, хто натиснув кнопку
     * @param chatId ідентифікатор чату повідомлення-джерела
     * @param sourceId ідентифікатор повідомлення з кнопкою
     * @param sourceText текст повідомлення-джерела або {@code null}
     * @param callbackId ідентифікатор для підтвердження натискання
     * @param data рядок, який Telegram передав із кнопки
     */
    record Callback(long userId, long chatId, int sourceId, String sourceText,
                    String callbackId, String data) implements Event {}

    /**
     * Забороняє створювати екземпляри статичного перетворювача оновлень.
     */
    private TelegramUpdateMapper() {}

    /**
     * Повертає null для оновлень, які бот ігнорує.
     * <p>
     * За наявності callback спочатку перевіряє автора й доступність повідомлення-джерела. Для звичайного
     * повідомлення вимагає текст, автора і приватний чат; інші оновлення не надходять до меню.
     *
     * @param update оновлення Telegram, отримане через long polling
     * @return внутрішня подія тексту чи кнопки або {@code null} для непідтримуваного оновлення
     */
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

    /**
     * Відділяє приватні чати з ботом від груп, каналів і повідомлень без відомостей про чат.
     *
     * @param message повідомлення Telegram із можливими відомостями про чат
     * @return {@code true}, якщо Telegram позначив чат як приватний чат з користувачем
     */
    private static boolean isPrivate(Message message) {
        return message.getChat() != null && message.getChat().isUserChat();
    }
}
