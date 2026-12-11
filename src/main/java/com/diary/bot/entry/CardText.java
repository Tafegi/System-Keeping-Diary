package com.diary.bot.entry;

/** Page limits count code points; Telegram offsets and message budgets use UTF-16. */
final class CardText {
    static final int PAGE_SIZE = 1800;
    static final int MESSAGE_LIMIT = 4096;

    /**
     * Забороняє створювати екземпляри утиліти розбиття тексту.
     */
    private CardText() {}

    /**
     * Межі та номер однієї сторінки опису.
     *
     * @param start початковий індекс у тексті включно
     * @param end кінцевий індекс у тексті виключно
     * @param previous початковий індекс попередньої сторінки або 0
     * @param number номер поточної сторінки від 1
     * @param total загальна кількість сторінок, не менша за 1
     */
    record Page(int start, int end, int previous, int number, int total) {}

    /**
     * Locate the page containing an offset, including offsets from older card buttons.
     *
     * @param text текст, з яким працює операція
     * @param offset позиція в описі, для якої потрібно показати сторінку
     * @return сторінка з вибраним зміщенням, її межами та кількістю сторінок
     */
    static Page pageAt(String text, int offset) {
        int target = start(text, offset);
        int previous = 0, selectedPrevious = 0, selectedStart = 0, selectedEnd = 0;
        int total = 0, number = 1;
        for (int from = 0; from < text.length();) {
            int end = next(text, from);
            total++;
            if (from <= target && target < end) {
                selectedStart = from;
                selectedEnd = end;
                selectedPrevious = previous;
                number = total;
            }
            previous = from;
            from = end;
        }
        return new Page(selectedStart, selectedEnd, selectedPrevious, number, Math.max(total, 1));
    }

    /**
     * Нормалізує зміщення з кнопки. Значення поза текстом повертається до початку, а позиція всередині
     * сурогатної пари пересувається на її першу половину.
     *
     * @param text текст, з яким працює операція
     * @param requested запропонований індекс у тексті, зокрема зі старої кнопки
     * @return допустимий індекс початку символу; 0 для значення поза текстом
     */
    static int start(String text, int requested) {
        if (requested <= 0 || requested >= text.length()) return 0;
        return Character.isLowSurrogate(text.charAt(requested)) ? requested - 1 : requested;
    }

    /**
     * Визначає кінець наступної сторінки: спершу враховує ліміт кодових точок, потім шукає зручну межу
     * читання.
     *
     * @param text текст, з яким працює операція
     * @param start початковий індекс частини в UTF-16, включно
     * @return індекс кінця сторінки, виключно
     */
    static int next(String text, int start) {
        int end = start;
        for (int n = 0; n < PAGE_SIZE && end < text.length(); n++) {
            end += Character.charCount(text.codePointAt(end));
        }
        return readableEnd(text, start, end);
    }

    /**
     * Визначає кінець частини повного тексту з урахуванням бюджету UTF-16 після заголовка. Не розділяє
     * сурогатну пару.
     *
     * @param text текст, з яким працює операція
     * @param start початковий індекс частини в UTF-16, включно
     * @param budget кількість одиниць UTF-16, доступна для цієї частини
     * @return індекс кінця частини, виключно
     */
    static int chunkEnd(String text, int start, int budget) {
        int end = start + Math.min(text.length() - start, budget);
        if (end < text.length() && Character.isLowSurrogate(text.charAt(end))) end--;
        return readableEnd(text, start, end);
    }

    /**
     * Keep separators in the text. Prefer a recent paragraph, then the last available word boundary.
     *
     * @param text текст, з яким працює операція
     * @param start початковий індекс частини в UTF-16, включно
     * @param limit верхня межа індексу, виключно для символів тексту
     * @return найкраща знайдена межа абзацу чи слова або заданий ліміт
     */
    private static int readableEnd(String text, int start, int limit) {
        if (limit == text.length()) return limit;
        int word = 0;
        int halfway = start + (limit - start) / 2;
        for (int index = limit; index > start; index--) {
            char before = text.charAt(index - 1);
            char after = text.charAt(index);
            if (before == '\r' && after == '\n') continue;
            if (index >= halfway && (before == '\n' || before == '\r' || before == '\u2029')) return index;
            if (word == 0 && (Character.isWhitespace(before) || Character.isWhitespace(after))) word = index;
            if (word != 0 && index < halfway) break;
        }
        return word == 0 ? limit : word;
    }
}
