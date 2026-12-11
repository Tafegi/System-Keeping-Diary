package com.diary.bot.folder;

import com.diary.bot.routing.IncomingMessage;
import com.diary.bot.ui.ChatUi;
import com.diary.bot.ui.MessageGateway;
import com.diary.domain.Folder;
import com.diary.domain.Folder.Listing;
import com.diary.service.FolderService;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Керує одним повідомленням дерева папок або вибору місця для переміщення запису. */
final class FolderBrowser {
    /**
     * Незмінні дані переміщення, прив’язані до картки, з якої відкрито вибір папки.
     *
     * @param entry ідентифікатор запису
     * @param sourceCard ідентифікатор повідомлення з карткою
     * @param refreshCard дія оновлення картки після успішного переміщення
     */
    record MoveRequest(long entry, int sourceCard, Runnable refreshCard) { }

    private final FolderMenu menu;
    private final FolderService folders;
    private final FolderMenu.EntryActions entries;
    private final MessageGateway gateway;
    private final ChatUi ui;
    private final long user;
    private final long chat;
    private final MoveRequest move;
    private Integer message;
    private Long folder;
    private boolean unfiled;
    private boolean rename;
    private long page;
    private Map<String, Runnable> actions = Map.of();

    /**
     * Створює сесію з окремим станом навігації та кнопок, не надсилаючи повідомлення.
     *
     * @param menu реєстр активних сесій і введення назви
     * @param folders сервіс дерева папок
     * @param entries переходи між папками та сценаріями записів
     * @param gateway шлюз, який надсилає та оновлює повідомлення
     * @param ui засіб прибирання повідомлень
     * @param user ідентифікатор власника даних
     * @param chat ідентифікатор чату
     * @param move дані переміщення або {@code null} для звичайного перегляду
     */
    FolderBrowser(FolderMenu menu, FolderService folders, FolderMenu.EntryActions entries,
                  MessageGateway gateway, ChatUi ui, long user, long chat, MoveRequest move) {
        this.menu = menu;
        this.folders = folders;
        this.entries = entries;
        this.gateway = gateway;
        this.ui = ui;
        this.user = user;
        this.chat = chat;
        this.move = move;
    }

    /** @return власник цієї сесії для реєстрації у меню */
    long owner() { return user; }

    /**
     * Перевіряє поточну папку для зовнішнього оновлення списку.
     *
     * @param target папка, у якій змінилися записи
     * @return чи збігається вона з поточним розташуванням
     */
    boolean isAt(Long target) { return Objects.equals(folder, target); }

    /**
     * Перевіряє, чи вибір папки відкрито з указаного повідомлення.
     *
     * @param source ідентифікатор повідомлення картки
     * @return чи саме ця картка запустила переміщення
     */
    boolean belongsToCard(int source) { return move != null && move.sourceCard() == source; }

    /**
     * Приймає назву або команду скасування з чату активної сесії.
     *
     * @param input повідомлення, спрямоване меню до цієї сесії
     * @return чи було прийнято повідомлення
     */
    boolean acceptName(IncomingMessage input) {
        if (chat != input.chatId()) return false;
        if (ChatUi.CANCEL.equals(input.text())) open(folder);
        else saveName(input.text());
        ui.remove(chat, input.messageId());
        return true;
    }

    /**
     * Пояснює помилку, не завершуючи введення назви.
     *
     * @param reason пояснення причини помилки
     */
    void showNameError(String reason) {
        var screen = new FolderScreen();
        screen.add("Скасувати", this::browse);
        show(screen, reason);
        menu.beginNaming(this);
    }

    /**
     * Виконує дію, якщо вона належить останньому показаному екрану.
     *
     * @param key локальний ключ кнопки після перевірки повідомлення в меню
     * @return підказка для застарілої кнопки або {@code null} після успіху
     */
    String press(String key) {
        Runnable action = actions.get(key);
        if (action == null) return "Ця кнопка вже неактуальна.";
        action.run();
        return null;
    }

    /**
     * Зіставляє натискання з повідомленням цієї сесії.
     *
     * @param chatId ідентифікатор чату з повідомленням
     * @param source ідентифікатор повідомлення, яке ініціювало дію
     * @return {@code true}, якщо ID повідомлення і чат збігаються із сесією
     */
    boolean matches(long chatId, int source) {
        return chat == chatId && message != null && message == source;
    }

    /**
     * Відкриває папку або корінь дерева з першої сторінки.
     *
     * @param target ідентифікатор папки або {@code null} для кореневого меню
     */
    void open(Long target) {
        folder = target;
        unfiled = false;
        page = 0;
        browse();
    }

    /** Відкриває першу сторінку записів без папки. */
    void openUnfiled() {
        folder = null;
        unfiled = true;
        page = 0;
        browse();
    }

    /**
     * Показує поточну сторінку дерева або вибору місця переміщення.
     * <p>
     * У режимі переміщення показує лише місця призначення, у звичайному перегляді папки може показувати і
     * записи. Якщо сторінка спорожніла після змін, повертається на початок списку.
     */
    void browse() {
        boolean root = folder == null && !unfiled;
        List<Folder> path = currentPath();
        String heading = FolderScreen.heading(root, unfiled, move != null, path);
        Listing listing = unfiled ? Listing.ENTRIES : move != null || root ? Listing.FOLDERS : Listing.BOTH;
        var items = move != null && unfiled ? List.<Folder.Item>of()
                : folders.page(user, folder, listing, page * FolderScreen.PAGE_SIZE, FolderScreen.PAGE_SIZE + 1);
        if (items.isEmpty() && page > 0) {
            page = 0;
            browse();
            return;
        }

        FolderScreen screen = new FolderScreen();
        screen.addItems(items, id -> open(id), id -> entries.showCard(user, chat, id));
        screen.pages(page, items.size() > FolderScreen.PAGE_SIZE, next -> { page = next; browse(); });
        heading += addLocationActions(screen, root, items.isEmpty());
        addNavigation(screen, root, path);
        show(screen, heading);
    }

    /**
     * Читає шлях власника; якщо папка зникла, повертає користувача до кореня.
     *
     * @return шлях до поточної папки або порожній список на верхньому рівні
     * @throws IllegalArgumentException якщо поточна папка недоступна; перед передаванням помилки меню
     *   відкриває корінь
     */
    private List<Folder> currentPath() {
        try {
            return folder == null ? List.of() : folders.path(user, folder);
        } catch (IllegalArgumentException missingFolder) {
            open(null);
            throw missingFolder;
        }
    }

    /**
     * Додає дії для розташування і повертає текст підказки порожньої папки.
     *
     * @param screen екран, до якого додаються сформовані кнопки
     * @param root чи показується кореневе меню папок
     * @param empty чи немає елементів у поточному розташуванні
     * @return підказка порожнього розділу або порожній рядок
     */
    private String addLocationActions(FolderScreen screen, boolean root, boolean empty) {
        if (root) {
            screen.add(FolderScreen.UNFILED, this::openUnfiled);
            if (move == null) screen.add("📄 Усі записи", this::allEntries);
        } else if (move != null) {
            screen.add("Перемістити сюди", this::moveHere);
        } else {
            screen.add("＋ Додати запис сюди", () -> entries.startInFolder(user, chat, folder));
            if (empty) return unfiled ? "\nЗаписів без папки немає." : "\nЦя папка порожня";
        }
        return "";
    }

    /**
     * Додає переходи й кнопки закриття в чинному порядку.
     *
     * @param screen екран, до якого додаються сформовані кнопки
     * @param root чи показується кореневе меню папок
     * @param path папки у порядку від кореня до поточної
     */
    private void addNavigation(FolderScreen screen, boolean root, List<Folder> path) {
        if (!unfiled) screen.add(root ? "＋ Створити папку" : "＋ Створити підпапку", () -> askName(false));
        if (!root) {
            screen.add("⬅️ Назад", () -> open(path.isEmpty() ? null : path.getLast().parentId()));
            if (!unfiled) screen.beside("🧭 Шлях", () -> pathPage(0));
        }
        if (folder != null && move == null) {
            screen.add("⚙️ Дії з папкою", this::folderActions);
            screen.beside("Закрити список", this::close);
        } else screen.add(move == null ? "Закрити список" : "Скасувати", this::close);
    }

    /**
     * Показує сторінку батьківських папок для швидкого переходу.
     *
     * @param number номер сторінки від нуля
     */
    private void pathPage(long number) {
        var path = folders.path(user, folder);
        var screen = FolderScreen.path(path, number, () -> open(null), id -> open(id), this::pathPage, this::browse);
        show(screen, "Перейти до папки");
    }

    /**
     * Передає поточне повідомлення списку записів і зберігає повернення.
     * <p>
     * Передає ID наявного повідомлення списку записів, щоб не створювати дубль. Повернення відновлює зв’язок
     * цього повідомлення з деревом папок.
     */
    private void allEntries() {
        int source = message;
        entries.showAll(user, chat, source, id -> {
            message = id;
            menu.restoreTree(this);
            open(null);
        });
        menu.detachTree(this);
    }

    /** Показує перейменування, видалення й повернення до перегляду. */
    private void folderActions() {
        FolderScreen screen = new FolderScreen();
        screen.add("Перейменувати", () -> askName(true));
        screen.add("Видалити папку", this::confirmDelete);
        screen.add("⬅️ Назад", this::browse);
        show(screen, "Дії з папкою\n" + menu.location(user, folder));
    }

    /** Пояснює, куди перейде вміст, і запитує підтвердження. */
    private void confirmDelete() {
        var path = folders.path(user, folder);
        var counts = folders.contents(user, folder);
        boolean root = path.size() == 1;
        String parent = root ? "верхній рівень" : "«" + path.get(path.size() - 2).name() + "»";
        FolderScreen screen = new FolderScreen();
        screen.add("Видалити папку", () -> open(folders.deleteAndPromote(user, folder)));
        screen.add("Скасувати", this::browse);
        show(screen, "Видалити папку «" + path.getLast().name() + "»?"
                + "\nЗаписи (" + counts.entries() + ") перейдуть у " + (root ? FolderScreen.UNFILED : parent)
                + ".\nПідпапки (" + counts.folders() + ") разом зі своїм вмістом перейдуть на рівень: " + parent + ".");
    }

    /**
     * Готує введення назви для створення або перейменування.
     *
     * @param renameExisting чи вводиться нова назва для наявної папки
     */
    private void askName(boolean renameExisting) {
        rename = renameExisting;
        FolderScreen screen = new FolderScreen();
        screen.add("Скасувати", this::browse);
        show(screen, (rename ? "Надішли нову назву папки." : "Надішли назву нової папки.")
                + "\n" + (folder == null ? "🏠 Усі папки" : menu.location(user, folder)));
        menu.beginNaming(this);
    }

    /**
     * Зберігає назву й повертає користувача до оновленого перегляду.
     *
     * @param name назва, яку ввів користувач
     */
    private void saveName(String name) {
        if (rename) folders.rename(user, folder, name);
        else folder = folders.create(user, folder, name);
        menu.endNaming(this);
        page = 0;
        browse();
    }

    /** Переміщує запис, закриває вибір і оновлює картку. */
    private void moveHere() {
        folders.moveEntry(user, move.entry(), folder);
        close();
        move.refreshCard().run();
        menu.refreshTree(user);
    }

    /** Прибирає повідомлення й реєстрацію цієї сесії. */
    void close() {
        ui.remove(chat, message);
        menu.unregister(this);
    }

    /**
     * Публікує екран і замінює дії лише після успішного показу в Telegram.
     *
     * @param screen підготовлені кнопки та їхні дії
     * @param text текст нового екрана
     */
    private void show(FolderScreen screen, String text) {
        message = message == null ? gateway.sendMenu(chat, text, screen.buttons())
                : gateway.editMenu(chat, message, text, screen.buttons());
        actions = screen.handlers();
        menu.endNaming(this);
    }
}
