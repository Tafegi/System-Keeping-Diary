package com.diary.bot.command;

import com.diary.bot.routing.IncomingMessage;
import com.diary.bot.ui.MessageGateway;
import com.diary.service.EntryService;

/** Видаляє запис після явного підтвердження. */
public class DeleteEntryCommand implements BotCommand {

    private static final String USAGE = "Формат: /delete 12";
    private static final String CONFIRM = "confirm";

    private final EntryService service;
    private final MessageGateway gateway;

    /**
     * Створює обробник команди.
     *
     * @param service сервіс видалення власних записів
     * @param gateway адаптер для підказки й результату
     */
    public DeleteEntryCommand(EntryService service, MessageGateway gateway) {
        this.service = service;
        this.gateway = gateway;
    }

    /** {@inheritDoc} */
    @Override
    public String name() {
        return "/delete";
    }

    /**
     * Підказує синтаксис підтвердження або видаляє власний запис після аргументу {@code confirm}.
     *
     * @param message вхідна команда користувача
     */
    @Override
    public void execute(IncomingMessage message) {
        String[] arguments = message.arguments().split("\\s+", 2);
        long id = parseId(arguments[0]);

        if (arguments.length == 1) {
            gateway.sendText(message.chatId(),
                    "Щоб видалити запис №" + id + ", надішли /delete " + id + " " + CONFIRM);
            return;
        }

        if (!CONFIRM.equals(arguments[1])) {
            throw new IllegalArgumentException(USAGE);
        }

        boolean deleted = service.deleteEntry(id, message.userId());
        gateway.sendText(message.chatId(), deleted ? "Запис видалено." : "Запис не знайдено.");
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