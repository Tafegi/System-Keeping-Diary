package com.diary.bot.routing;

import com.diary.bot.command.BotCommand;
import com.diary.bot.command.ListCommand;
import com.diary.bot.command.NewEntryCommand;
import com.diary.bot.entry.EntryMenu;
import com.diary.bot.folder.FolderMenu;
import com.diary.bot.ui.MessageGateway;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/**
 * Спрямовує вхідні повідомлення до зареєстрованих команд.
 *
 * <p>Під час створення будує таблицю команд. Кожна команда повинна мати
 * унікальну назву. Для невідомої команди маршрутизатор підказує {@code /start};
 * звичайний текст поза чернеткою ігнорується.
 *
 * <p>Якщо команда відхиляє введені дані через {@link IllegalArgumentException},
 * користувач отримує текст причини, якщо він є. Інші винятки типу
 * {@link RuntimeException}, що виникають під час виконання команди,
 * записуються в журнал, а користувачу надсилається загальне повідомлення.
 */
public class CommandRouter {

    /**
     * Обробляє навігацію, введення в меню та команди в порядку їхнього пріоритету.
     *
     * @param message вхідне повідомлення з даними відправника й чату
     * @param menu меню, яке обробляє діалог і захищає активне введення
     */
    public void handleText(IncomingMessage message, EntryMenu menu) {
        if (isMainMenuAction(message)) {
            menu.navigate(message, () -> route(message));
        } else if (!menu.handleText(message)) {
            route(message);
        }
    }

    static final String UNKNOWN_COMMAND_MESSAGE = "Невідома команда. Напишіть /start";
    public static final String GENERIC_ERROR_MESSAGE = "Сталася помилка, спробуйте пізніше";
    private static final Logger LOGGER = Logger.getLogger(CommandRouter.class.getName());

    private final Map<String, BotCommand> commands;
    private final MessageGateway gateway;

    /**
     * Реєструє команди за назвами, які повертає {@link BotCommand#name()}.
     *
     * @param commands команди з унікальними назвами
     * @param gateway  засіб надсилання підказок і повідомлень про помилки
     * @throws IllegalStateException якщо дві команди мають однакову назву
     */
    public CommandRouter(List<BotCommand> commands, MessageGateway gateway) {
        this.commands = commands.stream()
                .collect(Collectors.toMap(BotCommand::name, Function.identity()));
        this.gateway = gateway;
    }

    /**
     * Маршрутизує команди й натискання кнопок головного меню. «Додати запис» запускає введення,
     * «🕘 Останні» відкриває першу сторінку останніх записів через {@code /entries}, а «Мої записи» залишається
     * сумісною назвою для {@code /list} зі старої клавіатури.
     *
     * @param message повідомлення користувача
     */
    public void route(IncomingMessage message) {
        String button = keyboardCommand(message.text());
        String commandName = button == null ? message.command() : button;

        if (commandName.isEmpty()) {
            return;
        }

        if (NewEntryCommand.NAME.equals(button)) {
            message = new IncomingMessage(message.userId(), message.chatId(), button, message.messageId());
        }

        BotCommand command = commands.get(commandName);
        if (command == null) {
            gateway.sendText(message.chatId(), UNKNOWN_COMMAND_MESSAGE);
            return;
        }

        execute(command, message);
    }

    /**
     * Виконує знайдену команду. При помилці введення передає користувачу
     * причину відмови. Інші винятки типу {@link RuntimeException}, викинуті
     * командою, записує в журнал і надсилає загальне повідомлення про збій.
     *
     * @param command обробник, вибраний за назвою команди
     * @param message повідомлення, яке потрібно обробити
     */
    private void execute(BotCommand command, IncomingMessage message) {
        try {
            command.execute(message);
        } catch (IllegalArgumentException e) {
            reportInvalidInput(message, e);
        } catch (RuntimeException e) {
            LOGGER.log(Level.SEVERE, "Command failed: " + message.command(), e);
            gateway.sendText(message.chatId(), GENERIC_ERROR_MESSAGE);
        }
    }

    /**
     * Надсилає в чат пояснення помилки введення. Якщо повідомлення винятку
     * дорівнює {@code null}, використовує загальний текст помилки.
     *
     * @param message повідомлення, з якого береться ідентифікатор чату
     * @param error   виняток із поясненням причини відмови
     */
    private void reportInvalidInput(IncomingMessage message, IllegalArgumentException error) {
        String reason = error.getMessage();
        gateway.sendText(message.chatId(), reason == null ? GENERIC_ERROR_MESSAGE : reason);
    }

    /**
     * Зіставляє написи нижньої клавіатури з текстовими командами.
     *
     * @param text вхідний текст
     * @return назва команди або {@code null}, якщо напис не розпізнано
     */
    private String keyboardCommand(String text) {
        if (NewEntryCommand.BUTTON_TEXT.equals(text) || "Додати запис".equals(text) || "Створити запис".equals(text)) {
            return NewEntryCommand.NAME;
        }
        if (FolderMenu.BUTTON.equals(text)) return "/folders";
        if (EntryMenu.isEntriesButton(text)) {
            return EntryMenu.NAME;
        }
        if (ListCommand.BUTTON_TEXT.equals(text)) {
            return "/list";
        }
        return null;
    }

    /**
     * Розпізнає навігацію, яку потрібно перевірити до обробки чернетки.
     *
     * @param message вхідне повідомлення
     * @return чи є повідомлення відомою нижньою кнопкою або {@code /start} без аргументів
     */
    public boolean isMainMenuAction(IncomingMessage message) {
        return keyboardCommand(message.text()) != null || "/folders".equals(message.command())
                || ("/start".equals(message.command()) && message.arguments().isEmpty());
    }
}
