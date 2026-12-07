package com.diary.bot;

import com.diary.bot.command.BotCommand;
import com.diary.bot.command.ListCommand;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import com.diary.bot.command.NewEntryCommand;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import com.diary.domain.DiaryEntry;

/**
 * Спрямовує вхідні повідомлення до зареєстрованих команд.
 *
 * <p>Під час створення будує таблицю команд. Кожна команда повинна мати
 * унікальну назву. Якщо назву з повідомлення не знайдено, маршрутизатор
 * надсилає користувачу підказку звернутися до {@code /start}.
 *
 * <p>Після натискання «Створити запис» зберігає чернетку в пам’яті за ID
 * користувача та збирає заголовок і текст окремо. Зареєстрована команда
 * скидає незавершену чернетку цього користувача.
 *
 * <p>Якщо команда відхиляє введені дані через {@link IllegalArgumentException},
 * користувач отримує текст причини, якщо він є. Інші винятки типу
 * {@link RuntimeException}, що виникають під час виконання команди,
 * записуються в журнал, а користувачу надсилається загальне повідомлення.
 */
public class CommandRouter {

    static final String UNKNOWN_COMMAND_MESSAGE = "Невідома команда. Напишіть /start";
    static final String GENERIC_ERROR_MESSAGE = "Сталася помилка, спробуйте пізніше";
    private static final Logger LOGGER = Logger.getLogger(CommandRouter.class.getName());

    private final Map<String, BotCommand> commands;
    private final MessageGateway gateway;
    private static final String WAITING_FOR_TITLE = "";
    private final Map<Long, String> drafts = new ConcurrentHashMap<>();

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
     * Маршрутизує команди та приймає заголовок і текст чернетки
     * окремими повідомленнями.
     *
     * @param message повідомлення користувача
     */
    public void route(IncomingMessage message) {
        long userId = message.userId();
        String text = message.text();

        if (NewEntryCommand.BUTTON_TEXT.equals(text)) {
            gateway.sendText(message.chatId(), "Введи заголовок запису.");
            drafts.put(userId, WAITING_FOR_TITLE);
            return;
        }

        String commandName = message.command();

        if (ListCommand.BUTTON_TEXT.equals(text)) {
            commandName = "/list";
        }

        if (commandName.isEmpty()) {
            String draftTitle = drafts.get(userId);
            if (draftTitle != null) {
                handleDraftMessage(message, draftTitle);
                return;
            }
        }

        BotCommand command = commands.get(commandName);

        if (command == null) {
            gateway.sendText(message.chatId(), UNKNOWN_COMMAND_MESSAGE);
            return;
        }

        drafts.remove(userId);
        execute(command, message);
    }

    /**
     * Приймає заголовок або текст чернетки. За некоректного введення зберігає
     * поточний крок. Після отримання тексту прибирає чернетку й передає в
     * {@link NewEntryCommand} сформоване повідомлення з форматом {@code /new}.
     *
     * @param message повідомлення із заголовком або текстом
     * @param draftTitle заголовок чернетки або порожній рядок на першому етапі
     */
    private void handleDraftMessage(IncomingMessage message, String draftTitle) {
        String input = message.text() == null ? "" : message.text().strip();
        long chatId = message.chatId();
        long userId = message.userId();

        if (WAITING_FOR_TITLE.equals(draftTitle)) {
            if (input.isEmpty()
                    || input.length() > DiaryEntry.MAX_TITLE_LENGTH
                    || input.lines().count() > 1) {
                gateway.sendText(chatId,
                        "Введи заголовок в один рядок, до "
                                + DiaryEntry.MAX_TITLE_LENGTH + " символів.");
                return;
            }

            gateway.sendText(chatId, "Тепер введи текст запису.");
            drafts.put(userId, input);
            return;
        }

        if (input.isEmpty()) {
            gateway.sendText(chatId, "Текст запису порожній. Надішли його ще раз.");
            return;
        }

        BotCommand command = commands.get(NewEntryCommand.NAME);
        if (command == null) {
            gateway.sendText(chatId, UNKNOWN_COMMAND_MESSAGE);
            return;
        }

        drafts.remove(userId);
        String commandText = NewEntryCommand.NAME + " " + draftTitle + "\n" + input;
        execute(command, new IncomingMessage(userId, chatId, commandText));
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
}