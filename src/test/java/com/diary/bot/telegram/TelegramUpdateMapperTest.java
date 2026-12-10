package com.diary.bot.telegram;

import com.diary.bot.IncomingMessage;
import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.chat.Chat;
import org.telegram.telegrambots.meta.api.objects.message.Message;

import static org.junit.jupiter.api.Assertions.*;

class TelegramUpdateMapperTest {
    private final Update update = new Update();
    private final Message source = new Message();
    private final User author = new User(456L, "Автор", false);

    TelegramUpdateMapperTest() {
        var chat = new Chat(123L, "private");
        source.setChat(chat);
        source.setFrom(author);
        source.setMessageId(17);
        source.setText("  Мій запис  ");
        update.setMessage(source);
    }

    private CallbackQuery addCallback() {
        var query = new CallbackQuery();
        query.setFrom(author);
        query.setId("query-42");
        query.setData("entry:9");
        query.setMessage(source);
        update.setCallbackQuery(query);
        return query;
    }

    @Test void preservesTextAndIdentifiers() {
        assertEquals(new TelegramUpdateMapper.Text(new IncomingMessage(456, 123, "  Мій запис  ", 17)),
                TelegramUpdateMapper.map(update));
    }

    @Test void preservesCommandAndArguments() {
        source.setText("/new@DiaryBot Назва");
        var text = assertInstanceOf(TelegramUpdateMapper.Text.class, TelegramUpdateMapper.map(update));
        assertEquals("/new@DiaryBot Назва", text.message().text());
        assertEquals("/new", text.message().command());
    }

    @Test void mapsCallbackWithItsOwnAuthorAndSource() {
        addCallback();
        source.setFrom(null);
        assertEquals(new TelegramUpdateMapper.Callback(456, 123, 17, "  Мій запис  ", "query-42", "entry:9"),
                TelegramUpdateMapper.map(update));
    }

    @Test void ignoresGroupTextAndCallback() {
        source.getChat().setType("group");
        assertNull(TelegramUpdateMapper.map(update));
        addCallback();
        assertNull(TelegramUpdateMapper.map(update));
    }

    @Test void ignoresTextWithoutAuthor() {
        source.setFrom(null);
        assertNull(TelegramUpdateMapper.map(update));
    }

    @Test void ignoresCallbackWithoutAuthorEvenWhenUpdateAlsoContainsText() {
        addCallback().setFrom(null);
        assertNull(TelegramUpdateMapper.map(update));
    }

    @Test void ignoresUnsupportedUpdateAndNonTextMessage() {
        assertNull(TelegramUpdateMapper.map(new Update()));
        source.setText(null);
        assertNull(TelegramUpdateMapper.map(update));
    }

    @Test void ignoresCallbackWithoutSource() {
        addCallback().setMessage(null);
        assertNull(TelegramUpdateMapper.map(update));
    }

    @Test void acceptsCallbackFromMessageWithoutText() {
        source.setText(null);
        addCallback();
        assertEquals(new TelegramUpdateMapper.Callback(456, 123, 17, null, "query-42", "entry:9"),
                TelegramUpdateMapper.map(update));
    }
}
