package com.diary.bot.command;

import com.diary.bot.entry.EntryMenu;
import com.diary.bot.routing.IncomingMessage;

/** Готує чернетку й передає початок тексту зі скороченої команди /new. */
public class NewEntryCommand implements BotCommand {
    public static final String NAME = "/new";
    public static final String BUTTON_TEXT = "✍️ Додати запис";
    private final EntryMenu menu;

    /**
     * Створює обробник команди.
     *
     * @param menu меню, яке веде чернетку до збереження або скасування
     */
    public NewEntryCommand(EntryMenu menu) {
        this.menu = menu;
    }

    /** {@inheritDoc} */
    @Override
    public String name() {
        return NAME;
    }

    /**
     * Починає чернетку; аргументи стають назвою та, за наявності, першим фрагментом опису.
     *
     * @param message вхідна команда користувача
     */
    @Override
    public void execute(IncomingMessage message) {
        String raw = message.rawArguments();
        if (raw.isBlank()) {
            menu.startCreation(message, null, "");
            return;
        }
        int line = raw.indexOf('\n');
        String title = (line < 0 ? raw : raw.substring(0, line)).strip();
        menu.startCreation(message, title, line < 0 ? "" : raw.substring(line + 1));
    }
}
