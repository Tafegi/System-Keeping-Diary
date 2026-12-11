package com.diary;

import com.diary.bot.routing.CommandRouter;
import com.diary.bot.ui.ChatUi;
import com.diary.bot.telegram.DiaryBot;
import com.diary.bot.entry.EntryFormatter;
import com.diary.bot.ui.MessageGateway;
import com.diary.bot.telegram.TelegramMessageGateway;
import com.diary.bot.command.ListCommand;
import com.diary.bot.command.NewEntryCommand;
import com.diary.bot.command.StartCommand;
import com.diary.repository.DatabaseConnection;
import com.diary.repository.EntryRepository;
import com.diary.repository.JdbcEntryRepository;
import com.diary.repository.JdbcFolderRepository;
import com.diary.service.EntryService;
import com.diary.service.FolderService;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.longpolling.TelegramBotsLongPollingApplication;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import com.diary.bot.command.DeleteEntryCommand;
import com.diary.bot.command.EditEntryCommand;
import com.diary.bot.entry.EntryMenu;

import java.time.Clock;
import java.util.List;
import java.util.logging.Logger;

/**
 * Точка входу Telegram-бота для ведення щоденника.
 * Створює репозиторій, сервіс і команди та з'єднує їх із Telegram.
 */
public class Main {

    private static final String TOKEN_ENV_VARIABLE = "BOT_TOKEN";
    private static final Logger LOGGER = Logger.getLogger(Main.class.getName());

    /**
     * Реєструє бота й очікує оновлень від Telegram у режимі long polling.
     *
     * @param args аргументи командного рядка, які застосунок не використовує
     * @throws Exception якщо не вдалося зареєструвати бота, очікування було
     *                   перервано або виникла помилка під час закриття застосунку
     */
    public static void main(String[] args) throws Exception {
        String token = readToken();
        TelegramClient client = new OkHttpTelegramClient(token);
        DiaryBot bot = createBot(new TelegramMessageGateway(client));

        try (TelegramBotsLongPollingApplication application =
                     new TelegramBotsLongPollingApplication()) {
            application.registerBot(token, bot);
            LOGGER.info("Bot started");
            Thread.currentThread().join();
        }
    }

    /**
     * Читає токен бота зі змінної середовища {@code BOT_TOKEN}.
     *
     * @return токен для доступу до Telegram Bot API
     * @throws IllegalStateException якщо змінна відсутня, порожня або містить лише пропуски
     */
    private static String readToken() {
        String token = System.getenv(TOKEN_ENV_VARIABLE);
        if (token == null || token.isBlank()) {
            throw new IllegalStateException(TOKEN_ENV_VARIABLE + " is not set");
        }
        return token;
    }

    /**
     * Створює сервіс, меню записів і маршрутизатор із командами
     * {@code /start}, {@code /new}, {@code /list}, {@code /entries},
     * {@code /edit} і {@code /delete}.
     *
     * @param gateway засіб надсилання відповідей користувачу
     * @return бот із маршрутизатором текстових команд і меню для натискань кнопок
     * @throws IllegalStateException якщо файл конфігурації бази даних не вдалося прочитати
     */
    private static DiaryBot createBot(MessageGateway gateway) {
        var database = DatabaseConnection.fromProperties();
        EntryRepository repository = new JdbcEntryRepository(database);

        EntryService service = new EntryService(repository, Clock.system(EntryService.DIARY_ZONE));
        EntryFormatter formatter = new EntryFormatter();
        ChatUi ui = new ChatUi(gateway);
        FolderService folders = new FolderService(new JdbcFolderRepository(database));
        EntryMenu menu = new EntryMenu(service, gateway, ui, folders);

        CommandRouter router = new CommandRouter(List.of(
                menu,
                menu.folders(),
                new StartCommand(ui),
                new NewEntryCommand(menu),
                new ListCommand(service, formatter, gateway),
                new EditEntryCommand(menu),
                new DeleteEntryCommand(service, gateway)
        ), gateway);

        return new DiaryBot(router, menu);
    }
}
