package com.diary.bot;

import com.diary.domain.DiaryEntry;
import com.diary.service.EntryService;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Зберігає період і позицію одного списку записів.
 * Читає сторінку через сервіс та готує підписи й кнопки гортання.
 */
final class EntryListScreen {
    private static final int PAGE_SIZE = 5;
    private static final DateTimeFormatter BUTTON_DATE_FORMAT = DateTimeFormatter.ofPattern("dd.MM.uuuu");

    /**
     * Операції, які потребують доступу до повідомлень або навігації.
     * Список не бачить стан картки, чернетки чи сховища екранів.
     */
    interface View {
        /** Замінює список меню вибору періоду. */
        void showPeriods(boolean fromList, String text, MenuChoice... choices);

        /** Показує сторінку й прив’язує її кнопки до отриманого повідомлення. */
        void showListPage(String text, MenuChoice... choices);

        /** Відкриває вибраний запис після перевірки власника. */
        void open(long entryId);
    }

    private final long owner;
    private final EntryService service;
    private final View view;
    private boolean initialList;
    private boolean periodList;
    private int days;
    private long page;

    /** Створює список для одного власника з окремою навігацією та показом. */
    EntryListScreen(long owner, EntryService service, View view) {
        this.owner = owner;
        this.service = service;
        this.view = view;
    }

    /** Позначає першу сторінку, відкриту з головного меню або командою. */
    void markInitialList() { initialList = true; }

    /** Знімає позначку після взаємодії зі списком. */
    void clearInitialList() { initialList = false; }

    /** Повертає, чи варто замінити список під час переходу з головного меню. */
    boolean replaceOnNavigation() { return !periodList || initialList; }

    /** Повертає, чи поточне повідомлення є сторінкою зі списком записів. */
    boolean showingEntries() { return periodList; }

    /** Повертає тривалість поточного фільтра в днях; нуль означає весь час. */
    int days() { return days; }

    /** Повертає поточну сторінку, відлічену з нуля. */
    long page() { return page; }

    /** Формує підпис з датою, крім списку «За сьогодні», де дата однакова. */
    private static String entryButtonLabel(DiaryEntry entry, int period) {
        if (period == 1) {
            return entry.getTitle();
        }

        return entry.getTitle() + " · " + entry.getDate().format(BUTTON_DATE_FORMAT);
    }

    /** Відкриває вибір проміжку: сьогодні, сім днів, тридцять днів або весь час. */
    void periods() {
        boolean wasShowingEntries = periodList;
        periodList = false;
        view.showPeriods(wasShowingEntries, "За який період показати записи?",
                new MenuChoice("За сьогодні", () -> list(1, 0)),
                new MenuChoice("За тиждень", () -> list(7, 0)),
                new MenuChoice("За місяць", () -> list(30, 0)),
                new MenuChoice("За весь час", () -> list(0, 0)));
    }

    /** Показує задану сторінку без додаткового повідомлення. */
    void list(int period, long number) {
        list(period, number, "");
    }

    /** Завантажує до шести записів і показує п’ять із навігацією за потреби. */
    void list(int period, long number, String notice) {
        initialList = false;
        var entries = service.findPage(
                owner, period, number * PAGE_SIZE, PAGE_SIZE + 1
        );

        if (entries.isEmpty() && number > 0) {
            list(period, 0, notice);
            return;
        }

        List<MenuChoice> buttons = new ArrayList<>();

        var visibleEntries = entries.stream().limit(PAGE_SIZE).toList();
        Map<String, Integer> labelCounts = new HashMap<>();
        for (DiaryEntry entry : visibleEntries) {
            labelCounts.merge(entryButtonLabel(entry, period), 1, Integer::sum);
        }

        for (DiaryEntry entry : visibleEntries) {
            long id = entry.getId();
            String label = entryButtonLabel(entry, period);
            if (labelCounts.get(label) > 1) {
                label += " · №" + id;
            }
            buttons.add(new MenuChoice(label, () -> view.open(id)));
        }

        if (number > 0) {
            buttons.add(new MenuChoice("← Попередня", () -> list(period, number - 1)));
        }

        if (entries.size() > PAGE_SIZE) {
            buttons.add(new MenuChoice("Наступна →", () -> list(period, number + 1)));
        }

        buttons.add(new MenuChoice("Період", this::periods));

        String heading = switch (period) {
            case 1 -> "Записи за сьогодні";
            case 7 -> "Записи за тиждень";
            case 30 -> "Записи за місяць";
            default -> "Записи за весь час";
        };
        String text = heading + " · сторінка " + (number + 1);
        if (entries.isEmpty()) {
            text = heading + (period == 0 ? "\nНатисни «✍️ Додати запис», щоб створити перший запис."
                    : "\nЗа цей період записів немає.");
        }

        periodList = true;
        view.showListPage(notice + text, buttons.toArray(MenuChoice[]::new));
        days = period;
        page = number;
    }
}
