package com.diary.bot;

import com.diary.bot.command.BotCommand;
import com.diary.service.FolderService;
import com.diary.domain.Folder;
import com.diary.domain.Folder.Listing;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongConsumer;

/** Координує перегляд дерева папок і вибір місця переміщення запису. */
public final class FolderMenu implements BotCommand {
    public static final String BUTTON = "📁 Папки";
    static final String UNFILED = "📥 Без папки";
    private static final int PAGE = 5;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM");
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
    private final Map<Long, Browser> browsers = new HashMap<>();
    private final Map<Long, Browser> pickers = new HashMap<>();
    private final Map<Long, Browser> naming = new HashMap<>();

    /**
     * Підключає сервіс папок, переходи до записів і шлюз повідомлень.
     *
     * @param folders сервіс операцій із деревом папок
     * @param entries переходи до карток, списків і створення записів
     * @param gateway шлюз для надсилання й редагування повідомлень
     * @param ui контролер нижньої клавіатури й тимчасових повідомлень
     */
    FolderMenu(FolderService folders, EntryActions entries, MessageGateway gateway, ChatUi ui) {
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
    void openContaining(long user, long chat, Long folder) {
        Browser browser = freshBrowser(user, chat);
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
    private Browser freshBrowser(long user, long chat) {
        closePicker(user);
        entries.closeFolderLists(user, chat);
        Browser previous = browsers.get(user);
        if (previous != null) previous.close();
        Browser browser = new Browser(user, chat, null, null);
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
    void pick(long user, long chat, long entry, int source, Runnable refreshCard) {
        closePicker(user);
        Browser picker = new Browser(user, chat, entry, refreshCard);
        picker.sourceCard = source;
        pickers.put(user, picker);
        picker.open(null);
    }

    /**
     * Оновлює відкриту папку, якщо в ній не вводять назву.
     *
     * @param user ідентифікатор власника даних
     * @param folder ідентифікатор папки, яку потрібно перечитати, або {@code null}
     */
    void refresh(long user, Long folder) {
        Browser browser = browsers.get(user);
        if (browser != null && !isNaming(user) && java.util.Objects.equals(browser.folder, folder)) {
            browser.browse();
        }
    }

    /**
     * Закриває вибір папки лише для картки, яку сховали.
     *
     * @param user ідентифікатор власника даних
     * @param source ідентифікатор повідомлення, яке ініціювало дію
     */
    void cardHidden(long user, int source) {
        Browser picker = pickers.get(user);
        if (picker != null && picker.sourceCard == source) picker.close();
    }

    /**
     * Закриває активний вибір папки цього користувача.
     *
     * @param user ідентифікатор власника даних
     */
    private void closePicker(long user) {
        Browser old = pickers.get(user);
        if (old != null) old.close();
    }

    /**
     * Формує підпис розташування запису.
     *
     * @param user ідентифікатор власника даних
     * @param id ідентифікатор папки або {@code null} для розділу без папки
     * @return шлях до папки або підпис розділу «Без папки»
     */
    String location(long user, Long id) {
        return id == null ? UNFILED : breadcrumb(folders.path(user, id));
    }

    /**
     * Формує підпис папки або запису з датою.
     *
     * @param item підпапка або запис для кнопки списку
     * @return підпис з іконкою; для запису також дата
     */
    private static String itemLabel(Folder.Item item) {
        return item.isFolder() ? "📁 " + item.name() : "📄 " + item.name() + " · " + DATE.format(item.date());
    }

    /**
     * Формує шлях до папки, скорочуючи надто довгу середину.
     *
     * @param path папки у порядку від кореня до поточної
     * @return шлях зі стрілками між рівнями, зі скороченою серединою за потреби
     */
    private static String breadcrumb(List<Folder> path) {
        var names = path.stream().map(Folder::name).toList();
        String full = String.join(" › ", names);
        if (full.length() <= 200 || names.size() <= 3) return full;
        int last = names.size() - 1;
        return names.get(0) + " › … › " + names.get(last - 1) + " › " + names.get(last);
    }

    /**
     * Перевіряє, чи меню зараз чекає на назву папки.
     *
     * @param user ідентифікатор власника даних
     * @return {@code true}, якщо меню очікує на назву саме від цього користувача
     */
    boolean isNaming(long user) { return naming.containsKey(user); }

    /**
     * Приймає назву або скасування лише з чату поточної сесії.
     *
     * @param message вхідне повідомлення з даними відправника й чату
     * @return {@code true}, якщо повідомлення прийнято; {@code false} для іншого чату або відсутньої сесії
     */
    boolean acceptName(IncomingMessage message) {
        Browser browser = naming.get(message.userId());
        if (browser == null || browser.chat != message.chatId()) return false;
        if (ChatUi.CANCEL.equals(message.text())) browser.open(browser.folder);
        else browser.saveName(message.text());
        ui.remove(browser.chat, message.messageId());
        return true;
    }

    /**
     * Закриває вибір папки та незавершене введення її назви.
     *
     * @param user ідентифікатор власника даних
     */
    void leaveInput(long user) {
        closePicker(user);
        Browser browser = naming.get(user);
        if (browser != null) browser.close();
    }

    /**
     * Показує причину помилки й залишає введення активним.
     *
     * @param user ідентифікатор власника даних
     * @param reason пояснення, яке показується під час введення назви
     */
    void nameError(long user, String reason) {
        Browser browser = naming.get(user);
        if (browser == null) return;
        var screen = browser.new Screen();
        screen.add("Скасувати", browser::browse);
        screen.show(reason);
        naming.put(user, browser);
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
    String press(long user, long chat, int source, String key) {
        Browser browser = pickers.get(user);
        if (browser == null || !browser.matches(chat, source)) browser = browsers.get(user);
        if (browser == null || !browser.matches(chat, source)) return "Цей список уже закрито. Відкрий «Папки».";
        if (isNaming(user) && naming.get(user) != browser) return "Заверши введення назви або натисни «Скасувати».";
        Runnable action = browser.actions.get(key);
        if (action == null) return "Ця кнопка вже неактуальна.";
        action.run();
        return null;
    }

    /** Одна сесія дерева; під час переміщення також пам’ятає картку-джерело. */
    private final class Browser {
        final long user;
        final long chat;
        final Long moving;
        final Runnable refreshCard;
        int sourceCard;
        Integer message;
        Long folder;
        boolean unfiled;
        boolean rename;
        long page;
        Map<String, Runnable> actions = Map.of();

        /**
         * Створює сесію перегляду або вибору папки для переміщення.
         *
         * @param user ідентифікатор власника даних
         * @param chat ідентифікатор чату Telegram
         * @param moving ідентифікатор запису, який переміщують, або {@code null} для перегляду
         * @param refreshCard оновлення картки після переміщення або {@code null} для перегляду дерева
         */
        Browser(long user, long chat, Long moving, Runnable refreshCard) {
            this.user = user;
            this.chat = chat;
            this.moving = moving;
            this.refreshCard = refreshCard;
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
            String heading = browserHeading(root, path);
            Listing listing = unfiled ? Listing.ENTRIES : moving != null || root ? Listing.FOLDERS : Listing.BOTH;
            var items = moving != null && unfiled ? List.<Folder.Item>of()
                    : folders.page(user, folder, listing, page * PAGE, PAGE + 1);
            if (items.isEmpty() && page > 0) {
                page = 0;
                browse();
                return;
            }

            Screen screen = new Screen();
            addItems(screen, items);
            screen.pages(page, items.size() > PAGE, next -> { page = next; browse(); });
            heading += addLocationActions(screen, root, items.isEmpty());
            addNavigation(screen, root, path);
            screen.show(heading);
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
         * Формує заголовок поточного розташування та позначає режим переміщення.
         *
         * @param root чи показується кореневе меню папок
         * @param path папки у порядку від кореня до поточної
         * @return заголовок зі шляхом і префіксом переміщення, якщо вони потрібні
         */
        private String browserHeading(boolean root, List<Folder> path) {
            String heading = root ? "Папки" : unfiled ? UNFILED : path.getLast().name();
            if (path.size() > 1) heading += "\n" + breadcrumb(path);
            return moving == null ? heading : "Куди перемістити запис?\n" + heading;
        }

        /**
         * Додає до п’яти кнопок: папка веде глибше, запис відкриває картку.
         *
         * @param screen екран, до якого додаються сформовані кнопки
         * @param items елементи сторінки, включно із запасним для визначення наступної
         */
        private void addItems(Screen screen, List<Folder.Item> items) {
            var visible = items.stream().limit(PAGE).toList();
            var labels = visible.stream().map(FolderMenu::itemLabel).toList();
            for (int index = 0; index < visible.size(); index++) {
                var item = visible.get(index);
                String label = labels.get(index);
                if (java.util.Collections.frequency(labels, label) > 1) label += " · №" + item.id();
                if (item.isFolder()) screen.add(label, () -> open(item.id()));
                else screen.add(label, () -> entries.showCard(user, chat, item.id()));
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
        private String addLocationActions(Screen screen, boolean root, boolean empty) {
            if (root) {
                screen.add(UNFILED, this::openUnfiled);
                if (moving == null) screen.add("📄 Усі записи", this::allEntries);
            } else if (moving != null) {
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
        private void addNavigation(Screen screen, boolean root, List<Folder> path) {
            if (!unfiled) screen.add(root ? "＋ Створити папку" : "＋ Створити підпапку", () -> askName(false));
            if (!root) {
                screen.add("⬅️ Назад", () -> open(path.isEmpty() ? null : path.getLast().parentId()));
                if (!unfiled) screen.beside("🧭 Шлях", () -> pathPage(0));
            }
            if (folder != null && moving == null) {
                screen.add("⚙️ Дії з папкою", this::folderActions);
                screen.beside("Закрити список", this::close);
            } else screen.add(moving == null ? "Закрити список" : "Скасувати", this::close);
        }

        /**
         * Показує сторінку батьківських папок для швидкого переходу.
         *
         * @param number номер сторінки від нуля
         */
        void pathPage(long number) {
            var path = folders.path(user, folder);
            var ancestors = path.subList(0, path.size() - 1);
            Screen screen = new Screen();
            screen.add("🏠 Усі папки", () -> open(null));
            ancestors.stream().skip(number * PAGE).limit(PAGE).forEach(
                    ancestor -> screen.add("📁 " + ancestor.name(), () -> open(ancestor.id())));
            screen.pages(number, (number + 1) * PAGE < ancestors.size(), this::pathPage);
            screen.add("↩️ Повернутися до «" + path.getLast().name() + "»", this::browse);
            screen.show("Перейти до папки");
        }

        /**
         * Передає поточне повідомлення списку записів і зберігає повернення.
         * <p>
         * Передає ID наявного повідомлення списку записів, щоб не створювати дубль. Повернення відновлює зв’язок
         * цього повідомлення з деревом папок.
         */
        void allEntries() {
            int source = message;
            entries.showAll(user, chat, source, id -> {
                message = id;
                Browser previous = browsers.put(user, this);
                if (previous != null && previous != this) previous.close();
                open(null);
            });
            browsers.remove(user, this);
        }

        /** Показує перейменування, видалення й повернення до перегляду. */
        void folderActions() {
            Screen screen = new Screen();
            screen.add("Перейменувати", () -> askName(true));
            screen.add("Видалити папку", this::confirmDelete);
            screen.add("⬅️ Назад", this::browse);
            screen.show("Дії з папкою\n" + location(user, folder));
        }

        /** Пояснює, куди перейде вміст, і запитує підтвердження. */
        void confirmDelete() {
            var path = folders.path(user, folder);
            var counts = folders.contents(user, folder);
            boolean root = path.size() == 1;
            String parent = root ? "верхній рівень" : "«" + path.get(path.size() - 2).name() + "»";
            Screen screen = new Screen();
            screen.add("Видалити папку", () -> open(folders.deleteAndPromote(user, folder)));
            screen.add("Скасувати", this::browse);
            screen.show("Видалити папку «" + path.getLast().name() + "»?"
                    + "\nЗаписи (" + counts.entries() + ") перейдуть у " + (root ? UNFILED : parent)
                    + ".\nПідпапки (" + counts.folders() + ") разом зі своїм вмістом перейдуть на рівень: " + parent + ".");
        }

        /**
         * Готує введення назви для створення або перейменування.
         *
         * @param renameExisting чи вводиться нова назва для наявної папки
         */
        void askName(boolean renameExisting) {
            rename = renameExisting;
            Screen screen = new Screen();
            screen.add("Скасувати", this::browse);
            screen.show((rename ? "Надішли нову назву папки." : "Надішли назву нової папки.")
                    + "\n" + (folder == null ? "🏠 Усі папки" : location(user, folder)));
            naming.put(user, this);
        }

        /**
         * Зберігає назву й повертає користувача до оновленого перегляду.
         *
         * @param name назва, яку ввів користувач
         */
        void saveName(String name) {
            if (rename) folders.rename(user, folder, name);
            else folder = folders.create(user, folder, name);
            naming.remove(user, this);
            page = 0;
            browse();
        }

        /** Переміщує запис, закриває вибір і оновлює картку. */
        void moveHere() {
            folders.moveEntry(user, moving, folder);
            close();
            refreshCard.run();
            Browser browser = browsers.get(user);
            if (browser != null && !isNaming(user)) browser.browse();
        }

        /** Прибирає повідомлення й реєстрацію цієї сесії. */
        void close() {
            ui.remove(chat, message);
            browsers.remove(user, this);
            pickers.remove(user, this);
            naming.remove(user, this);
        }

        /** Готує кнопки й публікує їхні дії після успішного показу повідомлення. */
        private final class Screen {
            final List<MessageGateway.Button> buttons = new ArrayList<>();
            final Map<String, Runnable> handlers = new HashMap<>();

            /**
             * Розміщує дію на новому рядку.
             *
             * @param label підпис, який бачить користувач
             * @param action дія, що виконується після відповідного натискання
             */
            void add(String label, Runnable action) { button(label, action, false); }
            /**
             * Розміщує дію поруч із попередньою.
             *
             * @param label підпис, який бачить користувач
             * @param action дія, що виконується після відповідного натискання
             */
            void beside(String label, Runnable action) { button(label, action, true); }

            /**
             * Призначає тимчасовий ключ і додає кнопку з дією.
             *
             * @param label підпис, який бачить користувач
             * @param action дія, що виконується після відповідного натискання
             * @param sameRow чи розмістити кнопку в рядку з попередньою
             */
            void button(String label, Runnable action, boolean sameRow) {
                String key = CallbackData.folderKey();
                buttons.add(new MessageGateway.Button(label, key, sameRow));
                handlers.put(key, action);
            }

            /**
             * Додає стрілки лише для доступних сторінок.
             *
             * @param number індекс поточної сторінки від нуля
             * @param next чи існує наступна сторінка
             * @param select перехід на сторінку із заданим індексом від нуля
             */
            void pages(long number, boolean next, LongConsumer select) {
                if (number > 0) add("← Попередня", () -> select.accept(number - 1));
                if (next) button("Наступна →", () -> select.accept(number + 1), number > 0);
            }

            /**
             * Оновлює або надсилає повідомлення і реєструє показані кнопки.
             *
             * @param text текст, з яким працює операція
             */
            void show(String text) {
                message = message == null ? gateway.sendMenu(chat, text, buttons)
                        : gateway.editMenu(chat, message, text, buttons);
                actions = handlers;
                naming.remove(user, Browser.this);
            }
        }
    }
}
