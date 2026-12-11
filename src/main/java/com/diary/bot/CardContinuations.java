package com.diary.bot;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Зберігає продовження розгорнутих карток. Кожна група прив’язана до чату
 * та повідомлення своєї картки; остання частина пам’ятає, куди згорнути текст.
 */
final class CardContinuations {
    /** Адреса повідомлення всередині чату. */
    private record Message(long chat, int id) {}

    /** Власник, вихідна картка, запис і позиція читання до розгортання. */
    record ReadingPosition(long owner, int card, long entry, int offset) {}

    private final Map<Message, List<Integer>> partsByCard = new HashMap<>();
    private final Map<Message, ReadingPosition> positionsByLastPart = new HashMap<>();
    private final ScreenRenderer renderer;

    /** Підключає прибирання продовжень через наявний рендерер. */
    CardContinuations(ScreenRenderer renderer) {
        this.renderer = renderer;
    }

    /** Прив’язує непорожній список уже надісланих частин до конкретної картки. */
    void register(long chat, int card, long owner, long entry, int offset, List<Integer> parts) {
        partsByCard.put(new Message(chat, card), parts);
        positionsByLastPart.put(new Message(chat, parts.getLast()), new ReadingPosition(owner, card, entry, offset));
    }

    /** Повертає позицію для згортання з останньої частини або {@code null}. */
    ReadingPosition position(long chat, int lastPart) {
        return positionsByLastPart.get(new Message(chat, lastPart));
    }

    /** Прибирає тільки продовження цієї картки й робить останню кнопку неактуальною. */
    void remove(long chat, int card) {
        var parts = partsByCard.remove(new Message(chat, card));
        if (parts == null) return;
        positionsByLastPart.remove(new Message(chat, parts.getLast()));
        parts.forEach(id -> renderer.cleanup(chat, id));
    }

    /** Зберігає вже надіслані частини, якщо Telegram замінив повідомлення картки. */
    void transfer(long chat, int previous, int card, long owner, long entry, int offset) {
        if (previous == card) return;
        var parts = partsByCard.remove(new Message(chat, previous));
        if (parts != null) register(chat, card, owner, entry, offset, parts);
    }
}
