package com.diary.service;

import com.diary.domain.Folder;
import com.diary.domain.Folder.Contents;
import com.diary.domain.Folder.Item;
import com.diary.domain.Folder.Listing;
import com.diary.repository.FolderRepository;

import java.util.List;

/** Операції з деревом папок одного власника. */
public final class FolderService {
    private static final int MAX_NAME_LENGTH = 64;
    private final FolderRepository repository;

    public FolderService(FolderRepository repository) {
        this.repository = repository;
    }

    private static String validName(String value) {
        String name = value.strip();
        if (name.isBlank() || name.length() > MAX_NAME_LENGTH || name.codePoints().anyMatch(Character::isISOControl)
                || name.contains("\u2028") || name.contains("\u2029")) {
            throw new IllegalArgumentException("Введи назву папки одним рядком до 64 символів.");
        }
        return name;
    }

    public List<Folder> path(long user, long folder) {
        return repository.path(user, folder);
    }

    public List<Item> page(long user, Long parent, Listing listing, long offset, int limit) {
        return repository.page(user, parent, listing, offset, limit);
    }

    public long create(long user, Long parent, String name) {
        return repository.create(user, parent, validName(name));
    }

    public void rename(long user, long folder, String name) {
        repository.rename(user, folder, validName(name));
    }

    public Contents contents(long user, long folder) {
        return repository.contents(user, folder);
    }

    public Long deleteAndPromote(long user, long folder) {
        return repository.deleteAndPromote(user, folder);
    }

    public void moveEntry(long user, long entry, Long destination) {
        repository.moveEntry(user, entry, destination);
    }
}
