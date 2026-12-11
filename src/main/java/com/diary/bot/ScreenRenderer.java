package com.diary.bot;

import com.diary.bot.MessageGateway.Button;

import java.util.List;

/**
 * Надсилає, редагує та прибирає повідомлення через {@link MessageGateway}.
 * Сценарій передає текст, кнопки й адресу повідомлення; рендерер не зберігає їх.
 */
final class ScreenRenderer {
    private final MessageGateway gateway;
    private final ChatUi ui;

    ScreenRenderer(MessageGateway gateway, ChatUi ui) {
        this.gateway = gateway;
        this.ui = ui;
    }

    int menu(long chat, Integer source, String text, List<Button> buttons) {
        return source == null ? gateway.sendMenu(chat, text, buttons)
                : gateway.editMenu(chat, source, text, buttons);
    }

    int card(long chat, Integer source, String text, int titleStart, int titleLength, List<Button> buttons) {
        return gateway.card(chat, source, text, titleStart, titleLength, buttons);
    }

    int keyboard(long chat, String text, String... labels) {
        return gateway.sendKeyboard(chat, text, labels);
    }

    void buttons(long chat, int source, List<Button> buttons) {
        gateway.editButtons(chat, source, buttons);
    }

    void hide(long chat, int source) {
        gateway.hideMessage(chat, source);
    }

    /** Прибирання тимчасових повідомлень допускає відсутній ID або помилку Telegram. */
    void cleanup(long chat, Integer source) {
        ui.remove(chat, source);
    }
}
