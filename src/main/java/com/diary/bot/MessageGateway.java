package com.diary.bot;

import java.nio.file.Path;
import java.util.List;

/**
 * Визначає операції надсилання тексту, документів і кнопок клавіатури до чату.
 *
 * <p>Команди використовують цей інтерфейс для відповіді користувачу.
 * Реалізація {@link com.diary.bot.telegram.TelegramMessageGateway} доставляє повідомлення через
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
     * @param sameRow додати кнопку до попереднього рядка
     * @param data ключ дії, який отримує бот
     */
    record Button(String text, String data, boolean sameRow) {
        /**
         * Створює inline-кнопку, яка починає власний рядок.
         *
         * @param text текст, з яким працює операція
         * @param data рядок, який Telegram поверне після натискання кнопки
         */
        public Button(String text, String data) { this(text, data, false); }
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
     * Delivers one card, with a bold title specified in Telegram's UTF-16 offsets.
     *
     * @param chat ідентифікатор чату Telegram
     * @param source ідентифікатор картки для редагування або {@code null}, якщо картку надіслано вперше
     * @param text текст, з яким працює операція
     * @param titleStart початок жирної назви в повному тексті картки, в одиницях UTF-16
     * @param titleLength довжина жирної назви в одиницях UTF-16
     * @param buttons inline-кнопки в порядку показу
     * @return фактичний ідентифікатор картки
     */
    default int card(long chat, Integer source, String text, int titleStart, int titleLength,
                     java.util.List<Button> buttons) {
        return source == null ? sendMenu(chat, text, buttons) : editMenu(chat, source, text, buttons);
    }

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
    default int sendKeyboard(long chat, String text, String... labels) {
        return sendKeyboardRows(chat, text, labels.length == 0 ? List.of() : List.of(List.of(labels)));
    }

    /**
     * Надсилає нижню клавіатуру з указаними рядками. Порожній список прибирає клавіатуру.
     *
     * @param chat ідентифікатор чату Telegram
     * @param text текст, з яким працює операція
     * @param rows рядки нижньої клавіатури в порядку показу
     * @return ідентифікатор повідомлення з клавіатурою або 0, якщо реалізація його не надає
     */
    int sendKeyboardRows(long chat, String text, List<List<String>> rows);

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
