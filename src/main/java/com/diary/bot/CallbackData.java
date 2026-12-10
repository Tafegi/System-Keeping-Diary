package com.diary.bot;

import java.util.UUID;

/** Рядковий протокол inline-кнопок. Локальні ключі живуть разом з екраном. */
final class CallbackData {
    private static final String CARD = "card:";
    private static final String FOLDER = "folder:";
    private static final String DRAFT = "draft:";
    static final String HIDE = "hide";
    static final String COLLAPSE = "collapse";
    static final String CONTINUE = "continue";
    static final String DISCARD = "discard";
    static final String DRAFT_SAVE = DRAFT + "save";
    static final String DRAFT_CANCEL = DRAFT + "cancel";
    static final String SNAPSHOT_ACTIONS = "snapshot:actions";

    private CallbackData() {}

    record Card(long id, int offset, CallbackAction action) {
        String format() {
            return CARD + id + ":" + offset + ":" + action.wireName();
        }
    }

    static boolean isCard(String value) {
        return value != null && value.startsWith(CARD);
    }

    static boolean isFolder(String value) {
        return value.startsWith(FOLDER);
    }

    static boolean isDraft(String value) {
        return value.startsWith(DRAFT);
    }

    // Під час введення перевірка переходу передує розбору числових полів.
    static boolean requestsCardInputExit(String value) {
        return isCard(value) && (value.endsWith(":" + CallbackAction.ACTIONS.wireName())
                || value.endsWith(":" + CallbackAction.EDIT.wireName()));
    }

    static Card parseCard(String value) {
        if (!isCard(value)) return null;
        String[] parts = value.split(":", -1);
        if (parts.length != 4) return null;
        long id = Long.parseLong(parts[1]);
        int offset = Integer.parseInt(parts[2]);
        if (id <= 0 || offset < 0) return null;
        return new Card(id, offset, CallbackAction.fromWire(parts[3]));
    }

    static String screenKey() {
        return UUID.randomUUID().toString();
    }

    static String folderKey() {
        return FOLDER + screenKey();
    }
}
