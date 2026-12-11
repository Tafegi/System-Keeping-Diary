package com.diary.bot.entry;

import com.diary.bot.callback.CallbackData;
import com.diary.bot.ui.ChatUi;
import com.diary.bot.ui.MessageGateway;
import com.diary.bot.ui.ScreenRenderer;
import com.diary.domain.DiaryEntry;
import com.diary.service.EntryService;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

import static com.diary.bot.entry.EntryMenu.HIDE;

/** Стан одного повідомлення списку та переходів з нього; картки мають незалежні сесії. */
final class EntryListSession extends EntryMenu.MessageSession implements EntryListScreen.View {
    private final EntryMenu menu;
    private final Registry registry;
    private final EntryService service;
    IntConsumer returnToFolders;
    Integer entriesRequestId;
    final EntryListScreen listScreen;

    /**
     * Створює сесію списку, яка також може започатковувати чернетку нового запису.
     *
     * @param menu координатор переходів до карток та папок
     * @param registry реєстр повідомлень та поточного списку власника
     * @param user ідентифікатор власника даних
     * @param chat ідентифікатор приватного чату
     * @param service сервіс читання записів і збереження чернетки
     * @param ui контролер нижньої клавіатури
     * @param renderer засіб публікації екранів
     */
    EntryListSession(EntryMenu menu, Registry registry, long user, long chat, EntryService service,
                     ChatUi ui, ScreenRenderer renderer) {
        super(user, chat, service, ui, renderer);
        this.menu = menu;
        this.registry = registry;
        this.service = service;
        this.listScreen = new EntryListScreen(user, service, this);
    }

    /**
     * Додає кнопки повернення або закриття для поточного виду списку.
     *
     * @param handlers дії, які будуть доступні після показу повідомлення
     * @param buttons кнопки, які вже сформовано для виборів екрана
     */
    @Override
    void appendButtons(Map<String, Runnable> handlers, List<MessageGateway.Button> buttons) {
        if (returnToFolders != null) {
            String back = CallbackData.screenKey();
            handlers.put(back, () -> {
                registry.detachList(this);
                returnToFolders.accept(messageId);
            });
            buttons.add(new MessageGateway.Button("⬅️ До папок", back));
            String close = CallbackData.screenKey();
            handlers.put(close, this::hide);
            buttons.add(new MessageGateway.Button("Закрити список", close));
        } else if (listScreen.showingEntries()) {
            buttons.add(HIDE);
        } else {
            String close = CallbackData.screenKey();
            handlers.put(close, this::hide);
            buttons.add(new MessageGateway.Button("Закрити меню", close));
        }
    }

    /** {@inheritDoc} */
    @Override
    public void showPeriods(boolean fromList, String text, MenuChoice... choices) {
        if (fromList) {
            registry.activateList(this);
        }
        show(text, choices);
    }

    /** {@inheritDoc} */
    @Override
    public void showListPage(String text, MenuChoice... choices) {
        Integer previous = messageId;
        show(text, choices);
        registry.registerListPage(this, previous);
    }

    /**
     * Перечитує власний запис і відкриває нову картку або оновлює поточну.
     *
     * @param id ідентифікатор запису
     */
    @Override
    public void open(long id) {
        listScreen.clearInitialList();
        var result = service.findById(id, user);
        if (result.isEmpty()) {
            listScreen.list(listScreen.days(), listScreen.page(), "Запис уже недоступний.\n");
        } else {
            menu.newCard(user, chat).cardScreen.detail(result.get(), 0, "");
        }
    }

    /** Прибирає повідомлення екрана і пов’язаний стан, не видаляючи запис. */
    void hide() {
        registry.cleanListRequest(chat, entriesRequestId);
        if (listScreen.showingEntries()) registry.unregisterListMessage(chat, messageId);
        renderer.cleanup(chat, messageId);
        registry.releaseList(this);
        finishInput();
    }

    /** Після скасування закриває новий запис або відновлює наявну картку. */
    @Override
    public void returnAfterCancel() {
        hide();
    }

    /**
     * Після збереження оновлює клавіатуру, папку й показує нову картку.
     *
     * @param saved збережений запис з ідентифікатором із бази
     * @param destination ідентифікатор папки призначення або {@code null} для запису без папки
     */
    @Override
    public void created(DiaryEntry saved, Long destination) {
        finishInput();
        registry.releaseList(this);
        restoreKeyboard("Запис збережено.");
        menu.refreshFolderAfterCreation(user, destination);
        EntryCardSession card = menu.newCard(user, chat);
        card.messageId = messageId;
        card.cardScreen.detail(saved, 0, "");
    }

    /** Створення запису не відкриває редактор картки. */
    @Override
    public void showDraftCancel() {
        throw new IllegalStateException("Entry list cannot edit a card");
    }

    /** Для нового запису DraftFlow викликає created(), а не завершення редагування. */
    @Override
    public void afterUpdate(boolean updated, String notice) {
        throw new IllegalStateException("Entry list cannot finish a card update");
    }

    /** Прив’язує списки до повідомлень, а поточне введення та список — до власника. */
    static final class Registry {
        private record ListMessage(long chat, int id) { }

        private final ScreenRenderer renderer;
        private final Map<ListMessage, EntryListSession> lists = new HashMap<>();
        private final Map<Long, EntryListSession> sessions = new HashMap<>();
        private final Map<Long, Integer> lastEntriesButtonMessages = new HashMap<>();

        /** @param renderer засіб прибирання повідомлень-запитів */
        Registry(ScreenRenderer renderer) { this.renderer = renderer; }

        /** @return знімок списків для обходу, під час якого деякі можуть закритися */
        List<EntryListSession> openLists() { return List.copyOf(lists.values()); }

        /**
         * Повертає список, який показано в точному повідомленні.
         *
         * @param chat чат Telegram
         * @param source ID повідомлення у цьому чаті
         * @return знайдений список або {@code null}
         */
        EntryListSession find(long chat, int source) { return lists.get(new ListMessage(chat, source)); }

        /**
         * Повертає сесію, що зараз обслуговує власника.
         *
         * @param user власник записів
         * @return поточний список або введення нового запису
         */
        EntryListSession current(long user) { return sessions.get(user); }

        /**
         * Робить сесію поточною для власника, не закриваючи інші відкриті повідомлення.
         *
         * @param user власник записів
         * @param next нова поточна сесія
         */
        void setCurrent(long user, EntryListSession next) { sessions.put(user, next); }

        /** @param user власник, який закрив поточний екран */
        void clearCurrent(long user) { sessions.remove(user); }

        /**
         * Запам’ятовує останній запит списку та прибирає попередній, якщо вони різні.
         *
         * @param chat чат Telegram
         * @param request ID повідомлення зі свіжим запитом
         */
        void rememberRequest(long chat, Integer request) {
            Integer previous = lastEntriesButtonMessages.put(chat, request);
            if (!request.equals(previous)) renderer.cleanup(chat, previous);
        }

        /**
         * Визначає поточну сесію після переходу зі списку до вибору періоду.
         *
         * @param list список, повідомлення якого стане меню періодів
         */
        void activateList(EntryListSession list) {
            unregisterListMessage(list.chat, list.messageId);
            EntryListSession previous = sessions.put(list.user, list);
            if (previous != null && previous != list && !previous.listScreen.showingEntries()) previous.hide();
        }

        /**
         * Реєструє поточне повідомлення списку після його успішного показу.
         *
         * @param list список, який відповідає за це повідомлення
         * @param previous попереднє повідомлення або {@code null}, якщо список щойно створено
         */
        void registerListPage(EntryListSession list, Integer previous) {
            if (previous != null) unregisterListMessage(list.chat, previous);
            lists.put(new ListMessage(list.chat, list.messageId), list);
        }

        /**
         * Припиняє маршрутизацію до списку, поки його повідомлення показує дерево.
         *
         * @param list сесія, яка передає повідомлення меню папок
         */
        void detachList(EntryListSession list) {
            unregisterListMessage(list.chat, list.messageId);
            releaseList(list);
        }

        /** @param list сесія, яку більше не слід вважати поточною */
        void releaseList(EntryListSession list) { sessions.remove(list.user, list); }

        /**
         * Видаляє прив’язку кнопок до вказаного повідомлення.
         *
         * @param chat приватний чат
         * @param message ID повідомлення списку в цьому чаті
         */
        void unregisterListMessage(long chat, int message) { lists.remove(new ListMessage(chat, message)); }

        /**
         * Прибирає запит, тільки якщо він усе ще є останнім натисканням кнопки списку.
         *
         * @param chat приватний чат
         * @param request ID повідомлення-запиту або {@code null}
         */
        void cleanListRequest(long chat, Integer request) {
            if (request != null && lastEntriesButtonMessages.remove(chat, request)) renderer.cleanup(chat, request);
        }
    }
}
