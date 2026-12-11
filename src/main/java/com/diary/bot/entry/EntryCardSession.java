package com.diary.bot.entry;

import com.diary.bot.callback.CallbackData;
import com.diary.bot.ui.ChatUi;
import com.diary.bot.ui.MessageGateway;
import com.diary.bot.ui.ScreenRenderer;
import com.diary.domain.DiaryEntry;
import com.diary.service.EntryService;

import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

import static com.diary.bot.entry.EntryMenu.HIDE;

/** Стан однієї картки: повідомлення, запис, позиція читання та введення змін. */
final class EntryCardSession extends EntryMenu.MessageSession {
    private static final Logger LOG = Logger.getLogger(EntryMenu.class.getName());
    private final EntryMenu menu;
    private final EntryService service;
    private final CardContinuations continuations;
    final EntryCardScreen cardScreen;
    long entryId;
    int offset;
    DiaryEntry cardEntry;

    /**
     * Створює сесію картки, не надсилаючи повідомлення до першого показу.
     *
     * @param menu координатор активних редакторів і підтверджень
     * @param user власник запису
     * @param chat приватний чат Telegram
     * @param service сервіс читання, редагування та видалення запису
     * @param ui контролер нижньої клавіатури
     * @param renderer засіб оновлення повідомлень
     * @param continuations реєстр повідомлень повного перегляду
     * @param hasFolders чи доступні дії з папками
     */
    EntryCardSession(EntryMenu menu, long user, long chat, EntryService service, ChatUi ui,
                     ScreenRenderer renderer, CardContinuations continuations, boolean hasFolders) {
        super(user, chat, service, ui, renderer);
        this.menu = menu;
        this.service = service;
        this.continuations = continuations;
        this.cardScreen = new EntryCardScreen(this, renderer, hasFolders);
    }

    /** @return чи показано запис, початковий текст якого треба зберегти */
    @Override
    boolean preservesHintText() { return entryId != 0; }

    /**
     * Оновлює лише кнопки картки й призначає її активним редактором.
     *
     * @param choices підписи й дії кнопок поточного екрана
     */
    void controls(MenuChoice... choices) {
        render(lastText, true, choices);
        menu.registerEditor(this);
    }

    /**
     * Перечитує картку для її власника й залишає попередню позицію читання.
     *
     * @param id ідентифікатор запису
     */
    void open(long id) {
        service.findById(id, user).ifPresentOrElse(
                entry -> cardScreen.detail(entry, offset, ""), this::missing);
    }

    /**
     * Відкриває список із попереднім фільтром і сторінкою, якщо вони відомі.
     *
     * @param notice додаткове повідомлення для користувача; порожній рядок означає, що його немає
     */
    void backToList(String notice) {
        menu.backToList(user, chat, notice);
    }

    /** Показує вибір поля для редагування наявного запису. */
    void edit() {
        controls(new MenuChoice("Змінити назву", () -> {
                    controls(new MenuChoice("Скасувати", () -> open(entryId)));
                    draft.editTitle(entryId);
                    tapHint = "Надішли нову назву повідомленням.";
                }),
                new MenuChoice("Змінити опис", () -> {
                    draft.editBody(entryId, cardEntry.getTitle());
                    tapHint = "Надішли опис, потім натисни «Зберегти».";
                }),
                new MenuChoice("Назад", cardScreen::actionMenu));
    }

    /** Показує кнопки скасування на поточній картці. */
    @Override
    public void showDraftCancel() {
        controls(new MenuChoice(ChatUi.CANCEL, draft::requestCancel));
    }

    /** Після скасування закриває новий запис або відновлює наявну картку. */
    @Override
    public void returnAfterCancel() {
        open(entryId);
    }

    /** Створення нового запису завершується в сесії списку. */
    @Override
    public void created(DiaryEntry saved, Long destination) {
        throw new IllegalStateException("Entry card cannot finish creation");
    }

    /**
     * Після успішного оновлення показує нову картку й намагається зберегти попередню як знімок.
     * <p>
     * Відновлення клавіатури та кнопок старої картки не є частиною збереження в БД. Якщо редагування старого
     * повідомлення не вдалося, меню все одно намагається показати нову картку.
     *
     * @param updated чи знайшов і оновив сервіс запис власника
     * @param notice додаткове повідомлення для користувача; порожній рядок означає, що його немає
     */
    @Override
    public void afterUpdate(boolean updated, String notice) {
        finishInput();
        if (updated) {
            draft.cleanDraftMessages();
            Integer previousCard = messageId;
            messageId = null;
            // Оновлення в БД уже виконано: збої другорядних дій не блокують нову картку.
            updatePreviousCard(previousCard);
            restoreKeyboard(notice);
            try {
                service.findById(entryId, user).ifPresentOrElse(
                        entry -> cardScreen.detail(entry, 0, ""), this::missing);
            } finally {
                // Стара сесія не повинна приймати введення навіть після збою доставки.
                releaseEditor();
            }
        } else {
            missing();
        }
    }

    /**
     * Замінює дії попередньої картки без зміни її тексту; збій не скасовує оновлення.
     *
     * @param previousCard ID старої картки після збереження змін або {@code null}
     */
    private void updatePreviousCard(Integer previousCard) {
        if (previousCard == null) return;
        try {
            renderer.buttons(chat, previousCard,
                    List.of(new MessageGateway.Button("⚙️ Дії", CallbackData.SNAPSHOT_ACTIONS)));
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Could not update the previous card after saving", e);
        }
    }

    /**
     * Прив’язує ID продовжень до поточної картки й позиції читання.
     *
     * @param sent непорожній список ID надісланих продовжень у порядку показу
     */
    void registerParts(List<Integer> sent) {
        continuations.register(chat, messageId, user, entryId, offset, sent);
    }

    /** Запам’ятовує повідомлення, з якого можна підтвердити видалення. */
    void registerDeletePrompt() {
        menu.registerDeletePrompt(this);
    }

    /**
     * Прибирає продовження картки з указаним ID повідомлення.
     *
     * @param source ідентифікатор повідомлення, яке ініціювало дію
     */
    void clearParts(int source) {
        continuations.remove(chat, source);
    }

    /**
     * Знаходить підпис папки для запису поточного власника.
     *
     * @param folder ідентифікатор папки або {@code null}, якщо запис без папки
     * @return підпис розташування запису для поточного власника
     */
    String folderLabel(Long folder) {
        return menu.location(user, folder);
    }

    /** Знімає статус активного редактора, якщо він належить цій сесії. */
    void releaseEditor() {
        menu.releaseEditor(this);
    }

    /**
     * Переприв’язує продовження, якщо Telegram видав новий ID картки.
     *
     * @param previous попередній ідентифікатор повідомлення картки
     */
    void transferContinuations(int previous) {
        continuations.transfer(chat, previous, messageId, user, entryId, offset);
    }

    /** Видаляє запис власника й показує результат. */
    void delete() {
        boolean deleted = service.deleteEntry(entryId, user);
        continuations.remove(chat, messageId);
        finishInput();
        releaseEditor();
        if (deleted) {
            display("Запис видалено.", List.of(HIDE));
            backToList("");
        } else missing();
    }

    /** Закінчує редагування й повідомляє, що запис недоступний. */
    void missing() {
        finishInput();
        releaseEditor();
        display("Запис уже недоступний.", List.of(HIDE));
    }

}
