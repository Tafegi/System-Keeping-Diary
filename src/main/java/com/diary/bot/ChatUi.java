package com.diary.bot;

import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import com.diary.bot.command.NewEntryCommand;

/** Керує нижньою клавіатурою та прибиранням завершених повідомлень. */
public final class ChatUi {
    static final String SAVE = "Зберегти";
    static final String CANCEL = "Скасувати";
    private final MessageGateway gateway;
    private final Map<Long, Integer> homes = new HashMap<>();
    private static final Logger LOG = Logger.getLogger(ChatUi.class.getName());

    /**
     * Створює координатор нижньої клавіатури.
     *
     * @param gateway адаптер надсилання та прибирання повідомлень
     */
    public ChatUi(MessageGateway gateway) { this.gateway = gateway; }

    /**
     * Пробує прибрати повідомлення, не перериваючи основну дію при збої Telegram.
     *
     * @param chat ідентифікатор приватного чату
     * @param id ідентифікатор повідомлення або {@code null}, якщо його немає
     */
    void remove(long chat, Integer id) {
        if (id == null) return;
        try {
            gateway.hideMessage(chat, id);
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Message cleanup failed", e);
        }
    }
    /**
     * Прибирає відоме боту повідомлення головного меню.
     *
     * @param chat ідентифікатор приватного чату
     */
    void clearHome(long chat) { remove(chat, homes.remove(chat)); }
    /**
     * Показує головну клавіатуру зі стандартним підписом.
     *
     * @param chat ідентифікатор приватного чату
     */
    void home(long chat) { home(chat, "Головне меню"); }

    /**
     * Показує головну клавіатуру, якщо її повідомлення ще не відстежується.
     *
     * @param chat ідентифікатор приватного чату
     */
    void ensureHome(long chat) {
        if (!homes.containsKey(chat)) home(chat);
    }

    /**
     * Замінює повідомлення головного меню і запам’ятовує нове.
     *
     * @param chat ідентифікатор приватного чату
     * @param text текст над клавіатурою
     */
    public void home(long chat, String text) {
        clearHome(chat);
        homes.put(chat, gateway.sendKeyboardRows(chat, text, List.of(
                List.of(NewEntryCommand.BUTTON_TEXT), List.of(EntryMenu.RECENT_BUTTON, FolderMenu.BUTTON))));
    }
    /**
     * Просить ввести назву і показує нижню кнопку скасування.
     *
     * @param chat ідентифікатор приватного чату
     * @return ідентифікатор надісланого повідомлення
     * @param location підпис папки для підказки або {@code null}, якщо підпису немає
     */
    int askTitle(long chat, String location) {
        return gateway.sendKeyboard(chat, "Введи назву запису.\nМісце збереження: " + location, SAVE, CANCEL);
    }
    /**
     * Показує нижні кнопки збереження та скасування для опису.
     *
     * @param chat ідентифікатор приватного чату
     * @return ідентифікатор надісланого повідомлення
     * @param title заголовок запису
     */
    int draftKeyboard(long chat, String title) {
        return gateway.sendKeyboard(chat, "✍️ " + title, SAVE, CANCEL);
    }
}