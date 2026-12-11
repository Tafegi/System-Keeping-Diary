package com.diary.bot.folder;

import com.diary.bot.callback.CallbackData;
import com.diary.bot.ui.MessageGateway;
import com.diary.domain.Folder;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongConsumer;

/** Формує текст і кнопки одного екрана папок, не змінюючи навігацію або дані. */
final class FolderScreen {
    static final int PAGE_SIZE = 5;
    static final String UNFILED = "📥 Без папки";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM");
    private final List<MessageGateway.Button> buttons = new ArrayList<>();
    private final Map<String, Runnable> handlers = new HashMap<>();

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
    private void button(String label, Runnable action, boolean sameRow) {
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
     * Повертає кнопки в порядку, в якому вони мають з’явитися в Telegram.
     *
     * @return кнопки підготовленого екрана
     */
    List<MessageGateway.Button> buttons() { return buttons; }

    /**
     * Повертає дії для тих самих ключів, що й у списку кнопок.
     *
     * @return дії, які меню реєструє лише після успішного показу
     */
    Map<String, Runnable> handlers() { return handlers; }

    /**
     * Формує заголовок поточного розташування та позначає режим переміщення.
     *
     * @param root чи показується кореневе меню папок
     * @param unfiled чи відкрито розділ без папки
     * @param moving чи вибирається місце переміщення
     * @param path папки у порядку від кореня до поточної
     * @return заголовок зі шляхом і префіксом переміщення, якщо вони потрібні
     */
    static String heading(boolean root, boolean unfiled, boolean moving, List<Folder> path) {
        String heading = root ? "Папки" : unfiled ? UNFILED : path.getLast().name();
        if (path.size() > 1) heading += "\n" + breadcrumb(path);
        return moving ? "Куди перемістити запис?\n" + heading : heading;
    }

    /**
     * Додає до п’яти кнопок: папка веде глибше, запис відкриває картку.
     *
     * @param items елементи сторінки, включно із запасним для визначення наступної
     * @param openFolder перехід до вибраної підпапки
     * @param openEntry відкриття вибраного запису
     */
    void addItems(List<Folder.Item> items, LongConsumer openFolder, LongConsumer openEntry) {
        var visible = items.stream().limit(PAGE_SIZE).toList();
        var labels = visible.stream().map(FolderScreen::itemLabel).toList();
        for (int index = 0; index < visible.size(); index++) {
            var item = visible.get(index);
            String label = labels.get(index);
            if (java.util.Collections.frequency(labels, label) > 1) label += " · №" + item.id();
            if (item.isFolder()) add(label, () -> openFolder.accept(item.id()));
            else add(label, () -> openEntry.accept(item.id()));
        }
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
    static String breadcrumb(List<Folder> path) {
        var names = path.stream().map(Folder::name).toList();
        String full = String.join(" › ", names);
        if (full.length() <= 200 || names.size() <= 3) return full;
        int last = names.size() - 1;
        return names.get(0) + " › … › " + names.get(last - 1) + " › " + names.get(last);
    }

    /**
     * Готує перехід до кореня, батьківських папок і поточної папки.
     *
     * @param path шлях від кореня до поточної папки включно
     * @param number номер сторінки від нуля
     * @param openRoot повернення до кореня
     * @param openFolder перехід до предка за його ID
     * @param select перехід на іншу сторінку шляху
     * @param back повернення до поточної папки
     * @return екран вибору предка з кнопками гортання за потреби
     */
    static FolderScreen path(List<Folder> path, long number, Runnable openRoot,
                             LongConsumer openFolder, LongConsumer select, Runnable back) {
        var ancestors = path.subList(0, path.size() - 1);
        FolderScreen screen = new FolderScreen();
        screen.add("🏠 Усі папки", openRoot);
        ancestors.stream().skip(number * PAGE_SIZE).limit(PAGE_SIZE).forEach(ancestor ->
                screen.add("📁 " + ancestor.name(), () -> openFolder.accept(ancestor.id())));
        screen.pages(number, (number + 1) * PAGE_SIZE < ancestors.size(), select);
        screen.add("↩️ Повернутися до «" + path.getLast().name() + "»", back);
        return screen;
    }
}
