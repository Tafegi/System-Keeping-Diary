package com.diary.bot.callback;

import java.util.UUID;

/** Рядковий протокол inline-кнопок. Локальні ключі живуть разом з екраном. */
public final class CallbackData {
    private static final String CARD = "card:";
    private static final String FOLDER = "folder:";
    private static final String DRAFT = "draft:";
    public static final String HIDE = "hide";
    public static final String COLLAPSE = "collapse";
    public static final String CONTINUE = "continue";
    public static final String DISCARD = "discard";
    public static final String DRAFT_SAVE = DRAFT + "save";
    public static final String DRAFT_CANCEL = DRAFT + "cancel";
    public static final String SNAPSHOT_ACTIONS = "snapshot:actions";

    /**
     * Забороняє створювати екземпляри набору статичних операцій протоколу.
     */
    private CallbackData() {}

    /**
     * Параметри кнопки, достатні для відновлення дії над конкретним записом.
     *
     * @param id ідентифікатор запису
     * @param offset зміщення у тексті в одиницях UTF-16
     * @param action дія картки, закодована в кнопці
     */
    public record Card(long id, int offset, CallbackAction action) {
        /**
         * Кодує ID запису, позицію й дію у форматі {@code card:id:offset:action}, сумісному з уже надісланими
         * кнопками.
         *
         * @return рядок, який можна записати в дані inline-кнопки
         * @throws IllegalStateException якщо невідому дію не можна закодувати
         */
        public String format() {
            return CARD + id + ":" + offset + ":" + action.wireName();
        }
    }

    /**
     * Розпізнає префікс картки без розбору її числових полів.
     *
     * @param value callback-рядок, який може бути {@code null}
     * @return {@code true}, якщо рядок починається з префікса картки
     */
    public static boolean isCard(String value) {
        return value != null && value.startsWith(CARD);
    }

    /**
     * Розпізнає префікс тимчасових кнопок меню папок.
     *
     * @param value callback-рядок; очікується ненульове значення
     * @return {@code true}, якщо рядок починається з префікса меню папок
     * @throws NullPointerException якщо передано {@code null}
     */
    public static boolean isFolder(String value) {
        return value.startsWith(FOLDER);
    }

    /**
     * Розпізнає префікс кнопок збереження та скасування чернетки.
     *
     * @param value callback-рядок; очікується ненульове значення
     * @return {@code true}, якщо рядок починається з префікса дій чернетки
     * @throws NullPointerException якщо передано {@code null}
     */
    public static boolean isDraft(String value) {
        return value.startsWith(DRAFT);
    }

    // Під час введення перевірка переходу передує розбору числових полів.
    /**
     * Визначає, чи запит дій або редагування картки може потребувати підтвердження виходу з активної
     * чернетки. Перевірка виконується до розбору числових полів.
     *
     * @param value рядок, який потрібно перевірити або розібрати
     * @return {@code true} для кнопки дій або редагування картки
     */
    public static boolean requestsCardInputExit(String value) {
        return isCard(value) && (value.endsWith(":" + CallbackAction.ACTIONS.wireName())
                || value.endsWith(":" + CallbackAction.EDIT.wireName()));
    }

    /**
     * Розбирає чотири частини кнопки картки. Окремо перевіряє додатний ID запису та невід’ємну позицію;
     * невідома текстова дія не робить інші поля невалідними.
     *
     * @param value рядок, який потрібно перевірити або розібрати
     * @return розібрані дані або {@code null} для чужого формату, недодатного ID чи від’ємного зміщення
     * @throws NumberFormatException якщо ідентифікатор або позиція не є числом потрібного діапазону
     */
    public static Card parseCard(String value) {
        if (!isCard(value)) return null;
        String[] parts = value.split(":", -1);
        if (parts.length != 4) return null;
        long id = Long.parseLong(parts[1]);
        int offset = Integer.parseInt(parts[2]);
        if (id <= 0 || offset < 0) return null;
        return new Card(id, offset, CallbackAction.fromWire(parts[3]));
    }

    /**
     * Створює випадковий ключ локальної кнопки; сам ключ не містить ID або тексту запису.
     *
     * @return рядок випадкового UUID для дії поточного екрана
     */
    public static String screenKey() {
        return UUID.randomUUID().toString();
    }

    /**
     * Створює випадковий ключ із префіксом папок, щоб маршрутизатор передав кнопку відповідному меню.
     *
     * @return ключ папки, який маршрутизатор розпізнає за префіксом
     */
    public static String folderKey() {
        return FOLDER + screenKey();
    }
}
