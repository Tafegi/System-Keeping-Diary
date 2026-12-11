package com.diary.bot.entry;

import com.diary.bot.callback.CallbackAction;
import com.diary.bot.callback.CallbackData;
import com.diary.bot.folder.FolderMenu;
import com.diary.bot.ui.ScreenRenderer;
import com.diary.domain.DiaryEntry;

import java.util.Objects;

/** Виконує дії картки після того, як меню перевірило запис і власника. */
final class EntryCardActions {
    private final FolderMenu folders;
    private final ScreenRenderer renderer;

    /**
     * Зберігає залежності для переходів у папки й оновлення кнопок картки.
     *
     * @param folders меню папок або {@code null}, якщо папки не підключені
     * @param renderer засіб оновлення наявного повідомлення
     */
    EntryCardActions(FolderMenu folders, ScreenRenderer renderer) {
        this.folders = folders;
        this.renderer = renderer;
    }

    /**
     * Виконує дію картки; повний перегляд перед редагуванням або перенесенням згортається.
     *
     * @param card сесія перевіреної картки з поточним повідомленням і позицією
     * @param entry запис, прочитаний для власника, який натиснув кнопку
     * @param payload розібрані дані кнопки картки: запис, позиція та дія
     * @param source ідентифікатор повідомлення, яке ініціювало дію
     * @return підказка на першій або останній сторінці, інакше {@code null}
     */
    String run(EntryCardSession card, DiaryEntry entry, CallbackData.Card payload, int source) {
        CallbackAction action = payload.action();
        if (action == CallbackAction.FULL_EDIT || action == CallbackAction.FULL_MOVE) {
            card.cardScreen.detail(entry, card.offset, "");
            action = action == CallbackAction.FULL_EDIT ? CallbackAction.EDIT : CallbackAction.MOVE;
        }
        switch (action) {
            case EDGE_FIRST -> { return "Це перша сторінка."; }
            case EDGE_LAST -> { return "Це остання сторінка."; }
            case FOLDER -> Objects.requireNonNull(folders).openContaining(card.user, card.chat, entry.getFolderId());
            case EXPAND -> card.cardScreen.expand();
            case EXPANDED_ACTIONS -> card.cardScreen.actionButtons(true);
            case EXPANDED_CLOSE -> renderer.buttons(card.chat, source, card.cardScreen.fullButtons());
            case MOVE -> {
                card.cardScreen.detail(entry, card.offset, "");
                Objects.requireNonNull(folders).pick(card.user, card.chat, payload.id(), card.messageId, () -> card.open(payload.id()));
            }
            case VIEW -> card.cardScreen.detail(entry, payload.offset(), "");
            case ACTIONS -> card.cardScreen.actionMenu();
            case EDIT -> card.edit();
            case DELETE, FULL_DELETE -> card.cardScreen.confirmDelete(action == CallbackAction.FULL_DELETE);
            case LIST -> card.backToList("");
            default -> { }
        }
        return null;
    }
}
