package com.diary.bot.folder;

import com.diary.bot.command.BotCommand;
import com.diary.bot.routing.IncomingMessage;
import com.diary.bot.ui.ChatUi;
import com.diary.bot.ui.MessageGateway;
import com.diary.service.FolderService;

import java.util.HashMap;
import java.util.Map;

/** Координує перегляд дерева папок і вибір місця переміщення запису. */
public final class FolderMenu implements BotCommand {
    public static final String BUTTON = "📁 Папки";
    public static final String UNFILED = FolderScreen.UNFILED;
    private final FolderService folders;
    /** Переходи з папки до сценаріїв записів, які виконує меню щоденника. */
    public interface EntryActions {
        /**
         * Закриває списки, передані з дерева папок.
         *
         * @param user ідентифікатор власника даних
         * @param chat ідентифікатор чату Telegram
         */
        void closeFolderLists(long user, long chat);
        /**
         * Відкриває картку вибраного запису.
         *
         * @param user ідентифікатор власника даних
         * @param chat ідентифікатор чату Telegram
         * @param entry ідентифікатор запису
         */
        void showCard(long user, long chat, long entry);
        /**
         * Запускає введення нового запису з указаною папкою.
         *
         * @param user ідентифікатор власника даних
         * @param chat ідентифікатор чату Telegram
         * @param folder ідентифікатор папки
         */
        void startInFolder(long user, long chat, Long folder);
        /**
         * Показує всі записи з можливістю повернутися до папок.
         *
         * @param user ідентифікатор власника даних
         * @param chat ідентифікатор чату Telegram
         * @param source ідентифікатор повідомлення, яке ініціювало дію
         * @param returnToFolders перехід назад у меню папок, який отримує ID поточного повідомлення
         */
        void showAll(long user, long chat, int source, java.util.function.IntConsumer returnToFolders);
    }

    private final EntryActions entries;
    private final MessageGateway gateway;
    private final ChatUi ui;
    private final Map<Long, FolderBrowser> browsers = new HashMap<>();
    private final Map<Long, FolderBrowser> pickers = new HashMap<>();
    private final Map<Long, FolderBrowser> naming = new HashMap<>();

    /**
     * Підключає сервіс папок, переходи до записів і шлюз повідомлень.
     *
     * @param folders сервіс операцій із деревом папок
     * @param entries переходи до карток, списків і створення записів
     * @param gateway шлюз для надсилання й редагування повідомлень
     * @param ui контролер нижньої клавіатури й тимчасових повідомлень
     */
    public FolderMenu(FolderService folders, EntryActions entries, MessageGateway gateway, ChatUi ui) {
        this.folders = folders;
        this.entries = entries;
        this.gateway = gateway;
        this.ui = ui;
    }

    /**
     * Повертає назву команди для реєстрації в маршрутизаторі.
     *
     * @return ім’я слеш-команди {@code /folders}
     */
    @Override public String name() { return "/folders"; }

    /**
     * Відкриває свіжий корінь дерева та прибирає повідомлення-команду.
     *
     * @param message вхідне повідомлення з даними відправника й чату
     */
    @Override public void execute(IncomingMessage message) {
        long user = message.userId();
        ui.ensureHome(message.chatId());
        freshBrowser(user, message.chatId()).open(null);
        ui.remove(message.chatId(), message.messageId());
    }

    /**
     * Відкриває папку запису або список записів без папки.
     *
     * @param user ідентифікатор власника даних
     * @param chat ідентифікатор чату Telegram
     * @param folder папка запису або {@code null}, якщо запис зберігається без папки
     */
    public void openContaining(long user, long chat, Long folder) {
        FolderBrowser browser = freshBrowser(user, chat);
        if (folder == null) browser.openUnfiled();
        else browser.open(folder);
    }

    /**
     * Прибирає попередній перегляд і створює нову сесію дерева.
     *
     * @param user ідентифікатор власника даних
     * @param chat ідентифікатор чату Telegram
     * @return нова сесія дерева, зареєстрована для користувача
     */
    private FolderBrowser freshBrowser(long user, long chat) {
        closePicker(user);
        entries.closeFolderLists(user, chat);
        FolderBrowser previous = browsers.get(user);
        if (previous != null) previous.close();
        FolderBrowser browser = new FolderBrowser(this, folders, entries, gateway, ui, user, chat, null);
        browsers.put(user, browser);
        return browser;
    }

    /**
     * Запускає вибір папки для конкретної картки.
     *
     * @param user ідентифікатор власника даних
     * @param chat ідентифікатор чату Telegram
     * @param entry ідентифікатор запису
     * @param source ідентифікатор повідомлення, яке ініціювало дію
     * @param refreshCard дія оновлення картки після переміщення
     */
    public void pick(long user, long chat, long entry, int source, Runnable refreshCard) {
        closePicker(user);
        var move = new FolderBrowser.MoveRequest(entry, source, refreshCard);
        var picker = new FolderBrowser(this, folders, entries, gateway, ui, user, chat, move);
        pickers.put(user, picker);
        picker.open(null);
    }

    /**
     * Оновлює відкриту папку, якщо в ній не вводять назву.
     *
     * @param user ідентифікатор власника даних
     * @param folder ідентифікатор папки, яку потрібно перечитати, або {@code null}
     */
    public void refresh(long user, Long folder) {
        FolderBrowser browser = browsers.get(user);
        if (browser != null && !isNaming(user) && browser.isAt(folder)) {
            browser.browse();
        }
    }

    /**
     * Закриває вибір папки лише для картки, яку сховали.
     *
     * @param user ідентифікатор власника даних
     * @param source ідентифікатор повідомлення, яке ініціювало дію
     */
    public void cardHidden(long user, int source) {
        FolderBrowser picker = pickers.get(user);
        if (picker != null && picker.belongsToCard(source)) picker.close();
    }

    /**
     * Закриває активний вибір папки цього користувача.
     *
     * @param user ідентифікатор власника даних
     */
    private void closePicker(long user) {
        FolderBrowser old = pickers.get(user);
        if (old != null) old.close();
    }

    /**
     * Формує підпис розташування запису.
     *
     * @param user ідентифікатор власника даних
     * @param id ідентифікатор папки або {@code null} для розділу без папки
     * @return шлях до папки або підпис розділу «Без папки»
     */
    public String location(long user, Long id) {
        return id == null ? UNFILED : FolderScreen.breadcrumb(folders.path(user, id));
    }

    /**
     * Перевіряє, чи меню зараз чекає на назву папки.
     *
     * @param user ідентифікатор власника даних
     * @return {@code true}, якщо меню очікує на назву саме від цього користувача
     */
    public boolean isNaming(long user) { return naming.containsKey(user); }

    /**
     * Приймає назву або скасування лише з чату поточної сесії.
     *
     * @param message вхідне повідомлення з даними відправника й чату
     * @return {@code true}, якщо повідомлення прийнято; {@code false} для іншого чату або відсутньої сесії
     */
    public boolean acceptName(IncomingMessage message) {
        FolderBrowser browser = naming.get(message.userId());
        return browser != null && browser.acceptName(message);
    }

    /**
     * Закриває вибір папки та незавершене введення її назви.
     *
     * @param user ідентифікатор власника даних
     */
    public void leaveInput(long user) {
        closePicker(user);
        FolderBrowser browser = naming.get(user);
        if (browser != null) browser.close();
    }

    /**
     * Показує причину помилки й залишає введення активним.
     *
     * @param user ідентифікатор власника даних
     * @param reason пояснення, яке показується під час введення назви
     */
    public void nameError(long user, String reason) {
        FolderBrowser browser = naming.get(user);
        if (browser != null) browser.showNameError(reason);
    }

    /**
     * Виконує актуальну кнопку відповідного користувача, чату й повідомлення.
     *
     * @param user ідентифікатор власника даних
     * @param chat ідентифікатор чату Telegram
     * @param source ідентифікатор повідомлення, яке ініціювало дію
     * @param key локальний ключ кнопки поточного меню
     * @return підказка для закритого екрана чи застарілої кнопки або {@code null} після успіху
     */
    public String press(long user, long chat, int source, String key) {
        FolderBrowser browser = pickers.get(user);
        if (browser == null || !browser.matches(chat, source)) browser = browsers.get(user);
        if (browser == null || !browser.matches(chat, source)) return "Цей список уже закрито. Відкрий «Папки».";
        if (isNaming(user) && naming.get(user) != browser) return "Заверши введення назви або натисни «Скасувати».";
        return browser.press(key);
    }

    /**
     * Відновлює дерево після повернення зі списку записів.
     *
     * @param browser сесія, яка повторно використовує повідомлення списку
     */
    void restoreTree(FolderBrowser browser) {
        FolderBrowser previous = browsers.put(browser.owner(), browser);
        if (previous != null && previous != browser) previous.close();
    }

    /**
     * Припиняє маршрутизацію натискань до дерева, поки його повідомлення належить списку записів.
     *
     * @param browser сесія, яка передала своє повідомлення
     */
    void detachTree(FolderBrowser browser) { browsers.remove(browser.owner(), browser); }

    /**
     * Спрямовує наступний текст власника до сесії, яка чекає на назву.
     *
     * @param browser сесія, яка показала запит назви
     */
    void beginNaming(FolderBrowser browser) { naming.put(browser.owner(), browser); }

    /**
     * Припиняє введення назви лише для вказаної сесії.
     *
     * @param browser сесія, що більше не чекає на текст
     */
    void endNaming(FolderBrowser browser) { naming.remove(browser.owner(), browser); }

    /**
     * Прибирає закриту сесію з усіх реєстрів, не зачіпаючи іншу сесію того ж власника.
     *
     * @param browser сесія, повідомлення якої вже прибрано
     */
    void unregister(FolderBrowser browser) {
        detachTree(browser);
        pickers.remove(browser.owner(), browser);
        endNaming(browser);
    }

    /**
     * Перечитує відкрите дерево після переміщення, якщо воно не чекає на введення назви.
     *
     * @param user ідентифікатор власника
     */
    void refreshTree(long user) {
        FolderBrowser browser = browsers.get(user);
        if (browser != null && !isNaming(user)) browser.browse();
    }
}
