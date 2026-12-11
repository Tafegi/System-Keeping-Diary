package com.diary.bot.entry;

/**
 * Підпис і локальна дія кнопки меню. Ключ callback створюється під час показу.
 *
 * @param label текст, який бачить користувач
 * @param action дія, зареєстрована лише для показаного екрана
 * @param sameRow чи поставити кнопку поруч із попередньою
 */
record MenuChoice(String label, Runnable action, boolean sameRow) {
    /**
     * Створює кнопку на новому рядку.
     *
     * @param label підпис, який бачить користувач
     * @param action дія, що виконується після відповідного натискання
     */
    MenuChoice(String label, Runnable action) {
        this(label, action, false);
    }
}
