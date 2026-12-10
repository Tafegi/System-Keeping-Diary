package com.diary.repository;

import com.diary.domain.Folder;
import com.diary.domain.Folder.Contents;
import com.diary.domain.Folder.Item;
import com.diary.domain.Folder.Listing;

import java.util.List;

/** Operations on one owner's folder tree. A null parent denotes its root. */
public interface FolderRepository {
    List<Folder> path(long user, long folder);
    List<Item> page(long user, Long parent, Listing listing, long offset, int limit);
    long create(long user, Long parent, String name);
    void rename(long user, long folder, String name);
    Contents contents(long user, long folder);
    Long deleteAndPromote(long user, long folder);
    void moveEntry(long user, long entry, Long destination);
}
