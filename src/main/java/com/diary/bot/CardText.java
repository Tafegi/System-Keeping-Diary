package com.diary.bot;

/** Page limits count code points; Telegram offsets and message budgets use UTF-16. */
final class CardText {
    static final int PAGE_SIZE = 1800;
    static final int MESSAGE_LIMIT = 4096;

    private CardText() {}

    record Page(int start, int end, int previous, int number, int total) {}

    /** Locate the page containing an offset, including offsets from older card buttons. */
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

    static int start(String text, int requested) {
        if (requested <= 0 || requested >= text.length()) return 0;
        return Character.isLowSurrogate(text.charAt(requested)) ? requested - 1 : requested;
    }

    static int next(String text, int start) {
        int end = start;
        for (int n = 0; n < PAGE_SIZE && end < text.length(); n++) {
            end += Character.charCount(text.codePointAt(end));
        }
        return readableEnd(text, start, end);
    }

    static int chunkEnd(String text, int start, int budget) {
        int end = start + Math.min(text.length() - start, budget);
        if (end < text.length() && Character.isLowSurrogate(text.charAt(end))) end--;
        return readableEnd(text, start, end);
    }

    /** Keep separators in the text. Prefer a recent paragraph, then the last available word boundary. */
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
