package com.diary.repository;

import java.time.LocalDate;
import java.util.List;

/** Operations on one owner's folder tree. A null parent denotes its root. */
public interface FolderRepository {
    record Folder(long id, Long parentId, String name) {}
    record Item(long id, String name, LocalDate date) {
        public boolean isFolder() { return date == null; }
    }
    record Contents(long entries, long folders) {}
    enum Listing { FOLDERS, ENTRIES, BOTH }

    List<Folder> path(long user, long folder);
    List<Item> page(long user, Long parent, Listing listing, long offset, int limit);
    long create(long user, Long parent, String name);
    void rename(long user, long folder, String name);
    Contents contents(long user, long folder);
    Long deleteAndPromote(long user, long folder);
    void moveEntry(long user, long entry, Long destination);
}
