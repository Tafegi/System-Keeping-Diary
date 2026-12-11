package com.diary.domain;

import java.time.LocalDate;

/**
 * Папка, її вміст та режими перегляду дочірніх елементів.
 *
 * @param id ідентифікатор папки
 * @param parentId ідентифікатор батьківської папки або {@code null} для верхнього рівня
 * @param name назва папки
 */
public record Folder(long id, Long parentId, String name) {
    /**
     * Елемент списку, який представляє підпапку або запис.
     *
     * @param id ідентифікатор папки або запису
     * @param name назва папки чи заголовок запису
     * @param date дата створення запису або {@code null} для папки
     */
    public record Item(long id, String name, LocalDate date) {
        /**
         * Визначає тип елемента за датою: дата заповнюється лише для запису.
         *
         * @return {@code true} для папки, {@code false} для запису
         */
        public boolean isFolder() {
            return date == null;
        }
    }

    /**
     * Кількість прямих дочірніх елементів папки.
     *
     * @param entries кількість записів безпосередньо в папці
     * @param folders кількість її прямих підпапок
     */
    public record Contents(long entries, long folders) {}

    /**
     * Визначає, які елементи включати в сторінку: папки, записи або обидва типи.
     */
    public enum Listing { FOLDERS, ENTRIES, BOTH }
}
