package com.diary.bot.telegram;

import com.diary.bot.routing.IncomingMessage;
import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.chat.Chat;
import org.telegram.telegrambots.meta.api.objects.message.Message;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Перевіряє відповідність об’єктів Telegram SDK внутрішнім подіям та відхилення непідтримуваних
 * оновлень без викликів мережі.
 */
class TelegramUpdateMapperTest {
    private final Update update = new Update();
    private final Message source = new Message();
    private final User author = new User(456L, "Автор", false);

    /**
     * Ініціалізує тестове приватне повідомлення й оновлення з фіксованими ID, за якими перевірятиметься
     * відповідність полів.
     */
    TelegramUpdateMapperTest() {
        var chat = new Chat(123L, "private");
        source.setChat(chat);
        source.setFrom(author);
        source.setMessageId(17);
        source.setText("  Мій запис  ");
        update.setMessage(source);
    }

    /**
     * Додає до тестового оновлення натискання з фіксованим ID, callback-рядком, автором і
     * повідомленням-джерелом.
     *
     * @return натискання, встановлене в тестовому оновленні
     */
    private CallbackQuery addCallback() {
        var query = new CallbackQuery();
        query.setFrom(author);
        query.setId("query-42");
        query.setData("entry:9");
        query.setMessage(source);
        update.setCallbackQuery(query);
        return query;
    }

    /**
     * Передає текст із початковими та кінцевими пробілами. Перевіряє незмінний текст, ID автора, чату й
     * повідомлення в новій події.
     */
    @Test void preservesTextAndIdentifiers() {
        assertEquals(new TelegramUpdateMapper.Text(new IncomingMessage(456, 123, "  Мій запис  ", 17)),
                TelegramUpdateMapper.map(update));
    }

    /**
     * Перевіряє, що текст команди з іменем бота лишається незмінним, а модель може виділити слеш-команду
     * з цього тексту.
     */
    @Test void preservesCommandAndArguments() {
        source.setText("/new@DiaryBot Назва");
        var text = assertInstanceOf(TelegramUpdateMapper.Text.class, TelegramUpdateMapper.map(update));
        assertEquals("/new@DiaryBot Назва", text.message().text());
        assertEquals("/new", text.message().command());
    }

    /**
     * Підставляє натискання під повідомленням. Перевіряє окремо автора кнопки, джерело, видимий текст, ID
     * запиту та callback-дані.
     */
    @Test void mapsCallbackWithItsOwnAuthorAndSource() {
        addCallback();
        source.setFrom(null);
        assertEquals(new TelegramUpdateMapper.Callback(456, 123, 17, "  Мій запис  ", "query-42", "entry:9"),
                TelegramUpdateMapper.map(update));
    }

    /**
     * Переводить тестове повідомлення у груповий чат і перевіряє ігнорування як звичайного тексту, так і
     * кнопки.
     */
    @Test void ignoresGroupTextAndCallback() {
        source.getChat().setType("group");
        assertNull(TelegramUpdateMapper.map(update));
        addCallback();
        assertNull(TelegramUpdateMapper.map(update));
    }

    /**
     * Видаляє автора з текстового повідомлення. Неповне оновлення не повинно перетворюватися на внутрішню
     * подію.
     */
    @Test void ignoresTextWithoutAuthor() {
        source.setFrom(null);
        assertNull(TelegramUpdateMapper.map(update));
    }

    /**
     * Передає оновлення з текстом та callback без автора. Перевіряє, що невалідний callback не
     * провалюється до обробки тексту.
     */
    @Test void ignoresCallbackWithoutAuthorEvenWhenUpdateAlsoContainsText() {
        addCallback().setFrom(null);
        assertNull(TelegramUpdateMapper.map(update));
    }

    /**
     * Подає порожнє оновлення й окремо повідомлення без тексту. Обидва випадки мають повертати
     * відсутність події.
     */
    @Test void ignoresUnsupportedUpdateAndNonTextMessage() {
        assertNull(TelegramUpdateMapper.map(new Update()));
        source.setText(null);
        assertNull(TelegramUpdateMapper.map(update));
    }

    /**
     * Подає callback без повідомлення-джерела. Без адреси кнопки не слід створювати внутрішню подію.
     */
    @Test void ignoresCallbackWithoutSource() {
        addCallback().setMessage(null);
        assertNull(TelegramUpdateMapper.map(update));
    }

    /**
     * Подає callback із наявним джерелом без тексту. Подія має зберегти ідентифікатори, а поле видимого
     * тексту має дорівнювати {@code null}.
     */
    @Test void acceptsCallbackFromMessageWithoutText() {
        source.setText(null);
        addCallback();
        assertEquals(new TelegramUpdateMapper.Callback(456, 123, 17, null, "query-42", "entry:9"),
                TelegramUpdateMapper.map(update));
    }
}
