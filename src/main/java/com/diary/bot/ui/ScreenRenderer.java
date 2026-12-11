package com.diary.bot.ui;

import com.diary.bot.ui.MessageGateway.Button;

import java.util.List;

/**
 * Надсилає, редагує та прибирає повідомлення через {@link MessageGateway}.
 * Сценарій передає текст, кнопки й адресу повідомлення; рендерер не зберігає їх.
 */
public final class ScreenRenderer {
    private final MessageGateway gateway;
    private final ChatUi ui;

    /**
     * Підключає шлюз повідомлень і механізм безпечного прибирання тимчасового інтерфейсу.
     *
     * @param gateway шлюз для надсилання й редагування повідомлень
     * @param ui контролер нижньої клавіатури й тимчасових повідомлень
     */
    public ScreenRenderer(MessageGateway gateway, ChatUi ui) {
        this.gateway = gateway;
        this.ui = ui;
    }

    /**
     * Надсилає нове меню, якщо джерела немає; інакше просить шлюз оновити поточне повідомлення.
     *
     * @param chat ідентифікатор чату Telegram
     * @param source ідентифікатор наявного меню або {@code null}, щоб надіслати нове
     * @param text текст, з яким працює операція
     * @param buttons inline-кнопки в порядку показу
     * @return фактичний ідентифікатор показаного меню
     */
    public int menu(long chat, Integer source, String text, List<Button> buttons) {
        return source == null ? gateway.sendMenu(chat, text, buttons)
                : gateway.editMenu(chat, source, text, buttons);
    }

    /**
     * Показує картку з жирною назвою та inline-кнопками. Ознаки форматування й вибір повідомлення передає
     * шлюзу.
     *
     * @param chat ідентифікатор чату Telegram
     * @param source ідентифікатор картки для редагування або {@code null}, якщо картку надіслано вперше
     * @param text текст, з яким працює операція
     * @param titleStart початок жирної назви в повному тексті картки, в одиницях UTF-16
     * @param titleLength довжина жирної назви в одиницях UTF-16
     * @param buttons inline-кнопки в порядку показу
     * @return фактичний ідентифікатор картки, зокрема після заміни повідомлення
     */
    public int card(long chat, Integer source, String text, int titleStart, int titleLength, List<Button> buttons) {
        return gateway.card(chat, source, text, titleStart, titleLength, buttons);
    }

    /**
     * Надсилає повідомлення з кнопками нижньої клавіатури.
     *
     * @param chat ідентифікатор чату Telegram
     * @param text текст, з яким працює операція
     * @param labels підписи кнопок нижньої клавіатури
     * @return ідентифікатор повідомлення з нижньою клавіатурою
     */
    public int keyboard(long chat, String text, String... labels) {
        return gateway.sendKeyboard(chat, text, labels);
    }

    /**
     * Замінює тільки inline-кнопки наявного повідомлення, не змінюючи його текст.
     *
     * @param chat ідентифікатор чату Telegram
     * @param source ідентифікатор повідомлення, яке ініціювало дію
     * @param buttons inline-кнопки в порядку показу
     */
    public void buttons(long chat, int source, List<Button> buttons) {
        gateway.editButtons(chat, source, buttons);
    }

    /**
     * Просить шлюз прибрати конкретне повідомлення. Не виконує операцій над записом у базі даних.
     *
     * @param chat ідентифікатор чату Telegram
     * @param source ідентифікатор повідомлення, яке ініціювало дію
     */
    public void hide(long chat, int source) {
        gateway.hideMessage(chat, source);
    }

    /**
     * Прибирання тимчасових повідомлень допускає відсутній ID або помилку Telegram.
     *
     * @param chat ідентифікатор чату Telegram
     * @param source ідентифікатор тимчасового повідомлення або {@code null}, якщо його немає
     */
    public void cleanup(long chat, Integer source) {
        ui.remove(chat, source);
    }
}
