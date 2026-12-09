package com.diary.bot;

import java.nio.file.Path;

/**
 * Визначає операції надсилання тексту, документів і кнопок клавіатури до чату.
 *
 * <p>Команди використовують цей інтерфейс для відповіді користувачу.
 * Реалізація {@link TelegramMessageGateway} доставляє повідомлення через
 * Telegram, а в тестах її можна замінити тестовим об'єктом і перевірити
 * текст відповіді та ідентифікатор чату.
 */
public interface MessageGateway {
    /**
     * Надсилає текст до вказаного чату.
     *
     * @param chatId ідентифікатор чату призначення
     * @param text   текст повідомлення
     */
    void sendText(long chatId, String text);

    /**
     * Надсилає локальний файл до вказаного чату як документ.
     *
     * @param chatId ідентифікатор чату призначення
     * @param file   шлях до файлу, підготовленого для надсилання
     */
    void sendFile(long chatId, Path file);


    /**
     * Надсилає текст разом із кнопками клавіатури чату.
     * Натискання кнопки надсилає її напис як звичайне повідомлення.
     *
     * @param chatId      ідентифікатор чату призначення
     * @param text        текст повідомлення
     * @param buttonTexts написи на кнопках
     */
    void sendTextWithButtons(long chatId, String text, String... buttonTexts);

    /**
     * Кнопка під повідомленням.
     *
     * @param text напис, видимий користувачу
     * @param data ключ дії, який отримує бот
     */
    record Button(String text, String data) {
    }

    /**
     * Надсилає текст із кнопками під повідомленням.
     *
     * @param chatId  ідентифікатор чату призначення
     * @param text    непорожній текст повідомлення
     * @param buttons кнопки з видимими написами та ключами дій
     * @return ідентифікатор повідомлення з кнопками
     */
    int sendMenu(long chatId, String text, java.util.List<Button> buttons);


    /**
     * Замінює текст і кнопки меню; за потреби реалізація надсилає нове повідомлення.
     *
     * @param chatId ідентифікатор приватного чату
     * @param messageId ідентифікатор старого повідомлення
     * @param text новий текст
     * @param buttons нові кнопки
     * @return ідентифікатор актуального повідомлення
     */
    int editMenu(long chatId, int messageId, String text, java.util.List<Button> buttons);

    /**
     * Підтверджує Telegram отримання натискання кнопки під повідомленням.
     *
     * @param callbackId ідентифікатор запиту Telegram
     * @param hint коротка підказка або {@code null}, якщо достатньо підтвердження
     */
    void answerCallback(String callbackId, String hint);

    /**
     * Надсилає текст із нижньою клавіатурою.
     *
     * @param chat ідентифікатор приватного чату
     * @param text супровідне повідомлення
     * @param labels написи, які Telegram надсилатиме як звичайний текст
     * @return ідентифікатор надісланого повідомлення
     */
    int sendKeyboard(long chat, String text, String... labels);

    /**
     * Замінює лише кнопки під повідомленням, не змінюючи його текст.
     *
     * @param chatId ідентифікатор чату
     * @param messageId ідентифікатор повідомлення
     * @param buttons нові кнопки
     */
    void editButtons(long chatId, int messageId, java.util.List<Button> buttons);

    /**
     * Прибирає повідомлення або приховує вміст там, де Telegram це дозволяє.
     *
     * @param chatId ідентифікатор чату
     * @param messageId ідентифікатор повідомлення
     */
    void hideMessage(long chatId, int messageId);
}
