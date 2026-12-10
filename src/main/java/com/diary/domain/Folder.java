package com.diary.domain;

import java.time.LocalDate;

/** Папка, її вміст та режими перегляду дочірніх елементів. */
public record Folder(long id, Long parentId, String name) {
    public record Item(long id, String name, LocalDate date) {
        public boolean isFolder() {
            return date == null;
        }
    }

    public record Contents(long entries, long folders) {}

    public enum Listing { FOLDERS, ENTRIES, BOTH }
}
