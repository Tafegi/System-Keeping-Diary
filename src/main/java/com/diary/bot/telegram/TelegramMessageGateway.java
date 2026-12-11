package com.diary.bot.telegram;

import com.diary.bot.MessageGateway;

import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardRow;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;

import org.telegram.telegrambots.meta.api.methods.updatingmessages.DeleteMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageReplyMarkup;

import org.telegram.telegrambots.meta.api.objects.MessageEntity;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Адаптер між {@link MessageGateway} і клієнтом Telegram.
 *
 * <p>Текст надсилає через {@code SendMessage}. Якщо він довший за 4096 одиниць
 * UTF-16, ділить його на частини й надсилає їх послідовно. Для поділу
 * використовує останній доступний перенос рядка в межах ліміту.
 * Якщо такого переносу немає, розрізає текст на межі ліміту.
 *
 * <p>Файл із переданого шляху надсилає як документ через {@code SendDocument}.
 * Помилку Telegram API обгортає в {@link IllegalStateException},
 * зберігаючи початковий виняток як причину.
 */
public class TelegramMessageGateway implements MessageGateway {

    static final int MAX_MESSAGE_LENGTH = 4096;   // ліміт Telegram
    private static final char LINE_BREAK = '\n';

    private final TelegramClient client;
    /**
     * Створює адаптер для надсилання повідомлень через Telegram.
     *
     * @param client клієнт Telegram, який виконує запити від імені бота
     */
    public TelegramMessageGateway(TelegramClient client) {
        this.client = client;
    }

    /**
     * Надсилає текст у чат, послідовно відправляючи частини завдовжки
     * не більше {@value #MAX_MESSAGE_LENGTH} одиниць UTF-16.
     * Для порожнього рядка запит до Telegram не виконується.
     *
     * @param chatId ідентифікатор чату призначення
     * @param text повний текст повідомлення
     * @throws IllegalStateException якщо Telegram API повідомляє про помилку
     *         під час надсилання однієї з частин
     */
    @Override
    public void sendText(long chatId, String text) {
        for (String chunk : splitIntoChunks(text, MAX_MESSAGE_LENGTH)) {
            sendChunk(chatId, chunk);
        }
    }

    /**
     * Передає локальний файл до Telegram як документ.
     *
     * @param chatId ідентифікатор чату призначення
     * @param file шлях до файлу для надсилання
     * @throws IllegalStateException якщо Telegram API повідомляє про помилку надсилання
     */
    @Override
    public void sendFile(long chatId, Path file) {
        try {
            client.execute(SendDocument.builder()
                    .chatId(chatId)
                    .document(new InputFile(file.toFile()))
                    .build());
        } catch (TelegramApiException e) {
            throw new IllegalStateException("Failed to send file to chat " + chatId, e);
        }
    }

    /**
     * Надсилає одне повідомлення з кнопками в одному ряду.
     *
     * @param chatId ідентифікатор чату призначення
     * @param text текст повідомлення
     * @param buttonTexts написи на кнопках
     * @throws IllegalStateException якщо Telegram повернув помилку надсилання
     */
    @Override
    public void sendTextWithButtons(long chatId, String text, String... buttonTexts) {
        sendKeyboard(chatId, text, buttonTexts);
    }

    /** {@inheritDoc} */
    @Override
    public int sendKeyboardRows(long chatId, String text, List<List<String>> rows) {
        org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboard keyboard =
                rows.isEmpty()
                ? org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardRemove.builder().removeKeyboard(true).build()
                : ReplyKeyboardMarkup.builder()
                .keyboard(rows.stream().map(row -> new KeyboardRow(row.toArray(String[]::new))).toList())
                .isPersistent(true)
                .resizeKeyboard(true)
                .build();

        try {
            return client.execute(SendMessage.builder()
                    .chatId(chatId)
                    .text(text)
                    .replyMarkup(keyboard)
                    .build()).getMessageId();
        } catch (TelegramApiException e) {
            throw new IllegalStateException(
                    "Failed to send keyboard to chat " + chatId, e
            );
        }
    }

    /**
     * Додає кнопки під останньою частиною повідомлення. Кожна кнопка
     * починає рядок {@link InlineKeyboardMarkup}, якщо не вказано {@code sameRow}.
     *
     * @param chatId ідентифікатор чату призначення
     * @param text непорожній текст меню
     * @param buttons кнопки з написами та ключами дій
     * @throws IllegalStateException якщо Telegram повідомляє про помилку надсилання
     * @return ідентифікатор останньої частини, до якої прикріплено кнопки
     */
    @Override
    public int sendMenu(long chatId, String text, List<Button> buttons) {
        var chunks = splitIntoChunks(text, MAX_MESSAGE_LENGTH);

        for (int i = 0; i < chunks.size() - 1; i++) {
            sendChunk(chatId, chunks.get(i));
        }

        try {
            return client.execute(SendMessage.builder()
                    .chatId(chatId)
                    .text(chunks.getLast())
                    .replyMarkup(inlineKeyboard(buttons))
                    .build()).getMessageId();
        } catch (TelegramApiException e) {
            throw new IllegalStateException("Failed to send menu", e);
        }
    }

    /**
     * Надсилає або редагує картку, виділяючи назву через Telegram entity. Якщо попереднє повідомлення більше
     * не можна редагувати, надсилає нове; незмінене повідомлення вважає успішно показаним.
     *
     * @param chat ідентифікатор чату Telegram
     * @param source ідентифікатор картки для редагування або {@code null}, якщо картку надіслано вперше
     * @param text текст, з яким працює операція
     * @param titleStart початок жирної назви в повному тексті картки, в одиницях UTF-16
     * @param titleLength довжина жирної назви в одиницях UTF-16
     * @param buttons inline-кнопки в порядку показу
     * @return ідентифікатор відредагованої або нової картки
     * @throws IllegalStateException якщо Telegram відхилив показ картки і відновити його неможливо
     */
    @Override
    public int card(long chat, Integer source, String text, int titleStart, int titleLength, List<Button> buttons) {
        var title = MessageEntity.builder().type("bold").offset(titleStart).length(titleLength).build();
        var markup = inlineKeyboard(buttons);
        try {
            if (source == null) {
                return client.execute(SendMessage.builder().chatId(chat).text(text)
                        .entities(List.of(title)).replyMarkup(markup).build()).getMessageId();
            }
            client.execute(EditMessageText.builder().chatId(chat).messageId(source).text(text)
                    .entities(List.of(title)).replyMarkup(markup).build());
            return source;
        } catch (TelegramApiRequestException error) {
            String reason = String.valueOf(error.getApiResponse()).toLowerCase(java.util.Locale.ROOT);
            if (source != null && reason.contains("message is not modified")) return source;
            if (source != null && (reason.contains("message to edit not found") || reason.contains("message can't be edited"))) {
                return card(chat, null, text, titleStart, titleLength, buttons);
            }
            throw new IllegalStateException("Failed to display diary card", error);
        } catch (TelegramApiException error) {
            throw new IllegalStateException("Failed to display diary card", error);
        }
    }

    /** {@inheritDoc} Коли повідомлення вже не можна редагувати, надсилає нове. */
    @Override
    public int editMenu(long chatId, int messageId, String text, List<Button> buttons) {
        try {
            client.execute(EditMessageText.builder()
                    .chatId(chatId)
                    .messageId(messageId)
                    .text(text)
                    .replyMarkup(inlineKeyboard(buttons))
                    .build());
            return messageId;
        } catch (TelegramApiRequestException e) {
            String reason = String.valueOf(e.getApiResponse()).toLowerCase(java.util.Locale.ROOT);
            if (Integer.valueOf(400).equals(e.getErrorCode())) {
                if (reason.contains("message is not modified")) return messageId;
                if (reason.contains("message to edit not found") || reason.contains("message can't be edited")) {
                    return sendMenu(chatId, text, buttons);
                }
            }
            throw new IllegalStateException("Failed to edit menu", e);
        } catch (TelegramApiException e) {
            throw new IllegalStateException("Failed to edit menu", e);
        }
    }

    /** {@inheritDoc} Відповідь про незмінені кнопки не вважається збоєм. */
    @Override
    public void editButtons(long chatId, int messageId, List<Button> buttons) {
        try {
            client.execute(EditMessageReplyMarkup.builder().chatId(chatId).messageId(messageId)
                    .replyMarkup(inlineKeyboard(buttons)).build());
        } catch (TelegramApiRequestException e) {
            if (String.valueOf(e.getApiResponse()).contains("message is not modified")) return;
            throw new IllegalStateException("Failed to edit buttons", e);
        } catch (TelegramApiException e) {
            throw new IllegalStateException("Failed to edit buttons", e);
        }
    }

    /** {@inheritDoc} Якщо видалення старого повідомлення недоступне, пробує замінити його текст. */
    @Override
    public void hideMessage(long chatId, int messageId) {
        try {
            client.execute(DeleteMessage.builder().chatId(chatId).messageId(messageId).build());
        } catch (TelegramApiRequestException e) {
            String reason = String.valueOf(e.getApiResponse());
            if (reason.contains("message to delete not found")) return;
            if (!reason.contains("message can't be deleted")) {
                throw new IllegalStateException("Failed to remove message", e);
            }
            // Для давнього повідомлення Telegram дозволяє прибрати вміст редагуванням.
            try {
                client.execute(EditMessageText.builder().chatId(chatId).messageId(messageId)
                        .text("Прибрано.").replyMarkup(InlineKeyboardMarkup.builder()
                                .keyboard(List.of()).build()).build());
            } catch (TelegramApiException editError) {
                throw new IllegalStateException("Failed to hide old message", editError);
            }
        } catch (TelegramApiException e) {
            throw new IllegalStateException("Failed to remove message", e);
        }
    }

    /**
     * Формує клавіатуру під повідомленням з одним рядком на кнопку.
     *
     * @param buttons кнопки у порядку показу
     * @return клавіатура Telegram
     */
    private InlineKeyboardMarkup inlineKeyboard(List<Button> buttons) {
        var keyboard = InlineKeyboardMarkup.builder();

        InlineKeyboardRow row = null;
        for (Button button : buttons) {
            if (row == null || !button.sameRow()) {
                row = new InlineKeyboardRow();
                keyboard.keyboardRow(row);
            }
            row.add(InlineKeyboardButton.builder().text(button.text()).callbackData(button.data()).build());
        }

        return keyboard.build();
    }

    /**
     * Підтверджує натискання через {@link AnswerCallbackQuery}.
     *
     * @param callbackId ідентифікатор запиту Telegram
     * @throws IllegalStateException якщо Telegram не прийняв підтвердження
     * @param hint необов’язкова підказка для клієнта Telegram або {@code null}
     */
    @Override
    public void answerCallback(String callbackId, String hint) {
        try {
            client.execute(AnswerCallbackQuery.builder()
                    .callbackQueryId(callbackId)
                    .text(hint)
                    .build());
        } catch (TelegramApiException e) {
            throw new IllegalStateException("Failed to answer callback", e);
        }
    }

    /**
     * Надсилає одну підготовлену частину тексту окремим запитом до Telegram.
     *
     * @param chatId ідентифікатор чату призначення
     * @param chunk частина тексту в межах допустимої довжини
     * @throws IllegalStateException якщо Telegram API повідомляє про помилку надсилання
     */
    private void sendChunk(long chatId, String chunk) {
        try {
            client.execute(SendMessage.builder().chatId(chatId).text(chunk).build());
        } catch (TelegramApiException e) {
            throw new IllegalStateException("Failed to send message to chat " + chatId, e);
        }
    }

    /**
     * Ділить текст на частини в початковому порядку. За можливості використовує
     * останній перенос рядка в межах ліміту й відкидає перенос, на якому
     * відбувся поділ. Інакше розрізає текст на межі максимальної довжини.
     *
     * @param text текст для поділу
     * @param maxLength максимальна довжина однієї частини в одиницях UTF-16
     * @return частини тексту або порожній список для порожнього рядка
     * @throws IllegalArgumentException якщо {@code maxLength <= 0}
     */
    static List<String> splitIntoChunks(String text, int maxLength) {
        if (maxLength <= 0) {
            throw new IllegalArgumentException("maxLength must be positive");
        }
        List<String> chunks = new ArrayList<>();
        String remaining = text;
        while (remaining.length() > maxLength) {
            int lineBreak = remaining.lastIndexOf(LINE_BREAK, maxLength);
            if (lineBreak > 0) {
                chunks.add(remaining.substring(0, lineBreak));
                remaining = remaining.substring(lineBreak + 1);
            } else {
                chunks.add(remaining.substring(0, maxLength));
                remaining = remaining.substring(maxLength);
            }
        }
        if (!remaining.isEmpty()) {
            chunks.add(remaining);
        }
        return chunks;
    }
}
