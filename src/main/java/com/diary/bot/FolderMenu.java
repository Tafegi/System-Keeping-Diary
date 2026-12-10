package com.diary.bot;

import com.diary.bot.command.BotCommand;
import com.diary.repository.FolderRepository;
import com.diary.repository.FolderRepository.Folder;
import com.diary.repository.FolderRepository.Listing;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongConsumer;

/** Browses a folder tree or picks a destination using the same screens. */
public final class FolderMenu implements BotCommand {
    public static final String BUTTON = "📁 Папки";
    static final String UNFILED = "📥 Без папки";
    private static final int PAGE = 5;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM");
    private final FolderRepository folders;
    /** Entry screens that a folder can open, supplied by the existing diary UI. */
    public interface EntryActions {
        void closeFolderLists(long user, long chat);
        void showCard(long user, long chat, long entry);
        void startInFolder(long user, long chat, Long folder);
        void showAll(long user, long chat, int source, java.util.function.IntConsumer returnToFolders);
    }

    private final EntryActions entries;
    private final MessageGateway gateway;
    private final ChatUi ui;
    private final Map<Long, Browser> browsers = new HashMap<>();
    private final Map<Long, Browser> pickers = new HashMap<>();
    private final Map<Long, Browser> naming = new HashMap<>();

    FolderMenu(FolderRepository folders, EntryActions entries, MessageGateway gateway, ChatUi ui) {
        this.folders = folders;
        this.entries = entries;
        this.gateway = gateway;
        this.ui = ui;
    }

    @Override public String name() { return "/folders"; }

    @Override public void execute(IncomingMessage message) {
        long user = message.userId();
        ui.ensureHome(message.chatId());
        freshBrowser(user, message.chatId()).open(null);
        ui.remove(message.chatId(), message.messageId());
    }

    void openContaining(long user, long chat, Long folder) {
        Browser browser = freshBrowser(user, chat);
        if (folder == null) browser.openUnfiled();
        else browser.open(folder);
    }

    private Browser freshBrowser(long user, long chat) {
        closePicker(user);
        entries.closeFolderLists(user, chat);
        Browser previous = browsers.get(user);
        if (previous != null) previous.close();
        Browser browser = new Browser(user, chat, null, null);
        browsers.put(user, browser);
        return browser;
    }

    void pick(long user, long chat, long entry, int source, Runnable refreshCard) {
        closePicker(user);
        Browser picker = new Browser(user, chat, entry, refreshCard);
        picker.sourceCard = source;
        pickers.put(user, picker);
        picker.open(null);
    }

    void refresh(long user, Long folder) {
        Browser browser = browsers.get(user);
        if (browser != null && !isNaming(user) && java.util.Objects.equals(browser.folder, folder)) {
            browser.browse();
        }
    }

    void cardHidden(long user, int source) {
        Browser picker = pickers.get(user);
        if (picker != null && picker.sourceCard == source) picker.close();
    }

    private void closePicker(long user) {
        Browser old = pickers.get(user);
        if (old != null) old.close();
    }

    String location(long user, Long id) {
        return id == null ? UNFILED : breadcrumb(folders.path(user, id));
    }

    private static String itemLabel(FolderRepository.Item item) {
        return item.isFolder() ? "📁 " + item.name() : "📄 " + item.name() + " · " + DATE.format(item.date());
    }

    private static String breadcrumb(List<Folder> path) {
        var names = path.stream().map(Folder::name).toList();
        String full = String.join(" › ", names);
        if (full.length() <= 200 || names.size() <= 3) return full;
        int last = names.size() - 1;
        return names.get(0) + " › … › " + names.get(last - 1) + " › " + names.get(last);
    }

    boolean isNaming(long user) { return naming.containsKey(user); }

    boolean acceptName(IncomingMessage message) {
        Browser browser = naming.get(message.userId());
        if (browser == null || browser.chat != message.chatId()) return false;
        if (ChatUi.CANCEL.equals(message.text())) browser.open(browser.folder);
        else browser.saveName(message.text());
        ui.remove(browser.chat, message.messageId());
        return true;
    }

    void leaveInput(long user) {
        closePicker(user);
        Browser browser = naming.get(user);
        if (browser != null) browser.close();
    }

    void nameError(long user, String reason) {
        Browser browser = naming.get(user);
        if (browser == null) return;
        var screen = browser.new Screen();
        screen.add("Скасувати", browser::browse);
        screen.show(reason);
        naming.put(user, browser);
    }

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

    /** A browser belongs to a single user and Telegram message. A picker also remembers the originating card. */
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

        Browser(long user, long chat, Long moving, Runnable refreshCard) {
            this.user = user;
            this.chat = chat;
            this.moving = moving;
            this.refreshCard = refreshCard;
        }

        boolean matches(long chatId, int source) {
            return chat == chatId && message != null && message == source;
        }

        void open(Long target) {
            folder = target;
            unfiled = false;
            page = 0;
            browse();
        }

        void openUnfiled() {
            folder = null;
            unfiled = true;
            page = 0;
            browse();
        }

        void browse() {
            boolean root = folder == null && !unfiled;
            List<Folder> path;
            try {
                path = folder == null ? List.of() : folders.path(user, folder);
            } catch (IllegalArgumentException missingFolder) {
                open(null);
                throw missingFolder;
            }
            String heading = root ? "Папки" : unfiled ? UNFILED : path.getLast().name();
            if (path.size() > 1) heading += "\n" + breadcrumb(path);
            if (moving != null) heading = "Куди перемістити запис?\n" + heading;
            Screen screen = new Screen();
            Listing listing = unfiled ? Listing.ENTRIES : moving != null || root ? Listing.FOLDERS : Listing.BOTH;
            var items = moving != null && unfiled ? List.<FolderRepository.Item>of()
                    : folders.page(user, folder, listing, page * PAGE, PAGE + 1);
            if (items.isEmpty() && page > 0) {
                page = 0;
                browse();
                return;
            }
            var visible = items.stream().limit(PAGE).toList();
            var labels = visible.stream().map(FolderMenu::itemLabel).toList();
            for (int index = 0; index < visible.size(); index++) {
                var item = visible.get(index);
                String label = labels.get(index);
                if (java.util.Collections.frequency(labels, label) > 1) label += " · №" + item.id();
                if (item.isFolder()) screen.add(label, () -> open(item.id()));
                else screen.add(label, () -> entries.showCard(user, chat, item.id()));
            }
            screen.pages(page, items.size() > PAGE, next -> { page = next; browse(); });
            if (root) {
                screen.add(UNFILED, this::openUnfiled);
                if (moving == null) screen.add("📄 Усі записи", this::allEntries);
            } else if (moving != null) {
                screen.add("Перемістити сюди", this::moveHere);
            } else {
                if (items.isEmpty()) heading += unfiled ? "\nЗаписів без папки немає." : "\nЦя папка порожня";
                screen.add("＋ Додати запис сюди", () -> entries.startInFolder(user, chat, folder));
            }
            if (!unfiled) screen.add(root ? "＋ Створити папку" : "＋ Створити підпапку", () -> askName(false));
            if (!root) {
                screen.add("⬅️ Назад", () -> open(path.isEmpty() ? null : path.getLast().parentId()));
                if (!unfiled) screen.beside("🧭 Шлях", () -> pathPage(0));
            }
            if (folder != null && moving == null) {
                screen.add("⚙️ Дії з папкою", this::folderActions);
                screen.beside("Закрити список", this::close);
            } else screen.add(moving == null ? "Закрити список" : "Скасувати", this::close);
            screen.show(heading);
        }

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

        void folderActions() {
            Screen screen = new Screen();
            screen.add("Перейменувати", () -> askName(true));
            screen.add("Видалити папку", this::confirmDelete);
            screen.add("⬅️ Назад", this::browse);
            screen.show("Дії з папкою\n" + location(user, folder));
        }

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

        void askName(boolean renameExisting) {
            rename = renameExisting;
            Screen screen = new Screen();
            screen.add("Скасувати", this::browse);
            screen.show((rename ? "Надішли нову назву папки." : "Надішли назву нової папки.")
                    + "\n" + (folder == null ? "🏠 Усі папки" : location(user, folder)));
            naming.put(user, this);
        }

        void saveName(String name) {
            if (rename) folders.rename(user, folder, name);
            else folder = folders.create(user, folder, name);
            naming.remove(user, this);
            page = 0;
            browse();
        }

        void moveHere() {
            folders.moveEntry(user, moving, folder);
            close();
            refreshCard.run();
            Browser browser = browsers.get(user);
            if (browser != null && !isNaming(user)) browser.browse();
        }

        void close() {
            ui.remove(chat, message);
            browsers.remove(user, this);
            pickers.remove(user, this);
            naming.remove(user, this);
        }

        /** Publishes actions only after Telegram accepts the matching keyboard. */
        private final class Screen {
            final List<MessageGateway.Button> buttons = new ArrayList<>();
            final Map<String, Runnable> handlers = new HashMap<>();

            void add(String label, Runnable action) { button(label, action, false); }
            void beside(String label, Runnable action) { button(label, action, true); }

            void button(String label, Runnable action, boolean sameRow) {
                String key = "folder:" + UUID.randomUUID();
                buttons.add(new MessageGateway.Button(label, key, sameRow));
                handlers.put(key, action);
            }

            void pages(long number, boolean next, LongConsumer select) {
                if (number > 0) add("← Попередня", () -> select.accept(number - 1));
                if (next) button("Наступна →", () -> select.accept(number + 1), number > 0);
            }

            void show(String text) {
                message = message == null ? gateway.sendMenu(chat, text, buttons)
                        : gateway.editMenu(chat, message, text, buttons);
                actions = handlers;
                naming.remove(user, Browser.this);
            }
        }
    }
}
