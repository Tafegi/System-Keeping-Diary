package com.diary.bot.command;

import com.diary.bot.routing.IncomingMessage;
import com.diary.bot.entry.EntryMenu;

/** Обробляє команду редагування заголовка й тексту запису. */
public class EditEntryCommand implements BotCommand {

    private static final String USAGE =
            "Формат:\n/edit 12 Новий заголовок\nНовий текст";

    private final EntryMenu menu;

    /**
     * Створює обробник команди.
     *
     * @param menu меню, яке веде чернетку до збереження або скасування
     */
    public EditEntryCommand(EntryMenu menu) {
        this.menu = menu;
    }

    /** {@inheritDoc} */
    @Override
    public String name() {
        return "/edit";
    }

    /**
     * Виділяє номер, назву і початок опису; зміни зберігаються лише після підтвердження.
     *
     * @param message вхідна команда користувача
     */
    @Override
    public void execute(IncomingMessage message) {
        String arguments = message.rawArguments();
        int lineBreak = arguments.indexOf('\n');

        if (lineBreak < 0) {
            throw new IllegalArgumentException(USAGE);
        }

        String[] header = arguments.substring(0, lineBreak).strip().split("\\s+", 2);
        if (header.length != 2) {
            throw new IllegalArgumentException(USAGE);
        }

        long id = parseId(header[0]);
        String title = header[1].strip();
        menu.startUpdate(message, id, title, arguments.substring(lineBreak + 1));
    }

    /**
     * Читає додатний числовий ідентифікатор запису.
     *
     * @param value перший аргумент команди
     * @return додатний ідентифікатор
     * @throws IllegalArgumentException якщо аргумент не є додатним цілим числом
     */
    private long parseId(String value) {
        try {
            long id = Long.parseLong(value);
            if (id > 0) {
                return id;
            }
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(USAGE, e);
        }

        throw new IllegalArgumentException(USAGE);
    }
}
