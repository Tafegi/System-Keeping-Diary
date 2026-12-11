package com.diary.bot.entry;

import com.diary.bot.ui.ScreenRenderer;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Зберігає продовження розгорнутих карток. Кожна група прив’язана до чату
 * та повідомлення своєї картки; остання частина пам’ятає, куди згорнути текст.
 */
final class CardContinuations {
    /**
     * Адреса повідомлення всередині чату.
     *
     * @param chat ідентифікатор чату
     * @param id ідентифікатор повідомлення в цьому чаті
     */
    private record Message(long chat, int id) {}

    /**
     * Власник, вихідна картка, запис і позиція читання до розгортання.
     *
     * @param owner ідентифікатор власника
     * @param card ідентифікатор вихідної картки
     * @param entry ідентифікатор запису
     * @param offset позиція читання перед розгортанням
     */
    record ReadingPosition(long owner, int card, long entry, int offset) {}

    private final Map<Message, List<Integer>> partsByCard = new HashMap<>();
    private final Map<Message, ReadingPosition> positionsByLastPart = new HashMap<>();
    private final ScreenRenderer renderer;

    /**
     * Підключає прибирання продовжень через наявний рендерер.
     *
     * @param renderer рендерер для надсилання, редагування й прибирання повідомлень
     */
    CardContinuations(ScreenRenderer renderer) {
        this.renderer = renderer;
    }

    /**
     * Прив’язує непорожній список уже надісланих частин до конкретної картки.
     *
     * @param chat ідентифікатор чату Telegram
     * @param card ідентифікатор повідомлення основної картки
     * @param owner ідентифікатор власника записів
     * @param entry ідентифікатор запису
     * @param offset зміщення у тексті в одиницях UTF-16
     * @param parts непорожній список ID уже надісланих частин у порядку показу
     */
    void register(long chat, int card, long owner, long entry, int offset, List<Integer> parts) {
        partsByCard.put(new Message(chat, card), parts);
        positionsByLastPart.put(new Message(chat, parts.getLast()), new ReadingPosition(owner, card, entry, offset));
    }

    /**
     * Повертає позицію для згортання з останньої частини або {@code null}.
     *
     * @param chat ідентифікатор чату Telegram
     * @param lastPart ідентифікатор останнього повідомлення з продовженням
     * @return позиція згортання або {@code null}, якщо остання частина вже не зареєстрована
     */
    ReadingPosition position(long chat, int lastPart) {
        return positionsByLastPart.get(new Message(chat, lastPart));
    }

    /**
     * Прибирає тільки продовження цієї картки й робить останню кнопку неактуальною.
     *
     * @param chat ідентифікатор чату Telegram
     * @param card ідентифікатор повідомлення основної картки
     */
    void remove(long chat, int card) {
        var parts = partsByCard.remove(new Message(chat, card));
        if (parts == null) return;
        positionsByLastPart.remove(new Message(chat, parts.getLast()));
        parts.forEach(id -> renderer.cleanup(chat, id));
    }

    /**
     * Зберігає вже надіслані частини, якщо Telegram замінив повідомлення картки.
     *
     * @param chat ідентифікатор чату Telegram
     * @param previous попередній ідентифікатор повідомлення картки
     * @param card ідентифікатор повідомлення основної картки
     * @param owner ідентифікатор власника записів
     * @param entry ідентифікатор запису
     * @param offset зміщення у тексті в одиницях UTF-16
     */
    void transfer(long chat, int previous, int card, long owner, long entry, int offset) {
        if (previous == card) return;
        var parts = partsByCard.remove(new Message(chat, previous));
        if (parts != null) register(chat, card, owner, entry, offset, parts);
    }
}
