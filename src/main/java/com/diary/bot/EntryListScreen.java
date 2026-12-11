package com.diary.bot;

import com.diary.bot.EntryMenu.Choice;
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

    private final EntryMenu.Session session;
    private final EntryService service;
    boolean initialList;
    boolean periodList;
    int days;
    long page;

    EntryListScreen(EntryMenu.Session session, EntryService service) {
        this.session = session;
        this.service = service;
    }

    /** Формує підпис з датою, крім списку «За сьогодні», де дата однакова. */
    private static String entryButtonLabel(DiaryEntry entry, int period) {
        if (period == 1) {
            return entry.getTitle();
        }

        return entry.getTitle() + " · " + entry.getDate().format(BUTTON_DATE_FORMAT);
    }

    /** Відкриває вибір проміжку: сьогодні, сім днів, тридцять днів або весь час. */
    void periods() {
        if (periodList) {
            session.leaveListForPeriods();
        }
        session.show("За який період показати записи?",
                new Choice("За сьогодні", () -> list(1, 0)),
                new Choice("За тиждень", () -> list(7, 0)),
                new Choice("За місяць", () -> list(30, 0)),
                new Choice("За весь час", () -> list(0, 0)));
    }

    /** Показує задану сторінку без додаткового повідомлення. */
    void list(int period, long number) {
        list(period, number, "");
    }

    /** Завантажує до шести записів і показує п’ять із навігацією за потреби. */
    void list(int period, long number, String notice) {
        initialList = false;
        var entries = service.findPage(
                session.user, period, number * PAGE_SIZE, PAGE_SIZE + 1
        );

        if (entries.isEmpty() && number > 0) {
            list(period, 0, notice);
            return;
        }

        List<Choice> buttons = new ArrayList<>();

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
            buttons.add(new Choice(label, () -> session.open(id)));
        }

        if (number > 0) {
            buttons.add(new Choice("← Попередня", () -> list(period, number - 1)));
        }

        if (entries.size() > PAGE_SIZE) {
            buttons.add(new Choice("Наступна →", () -> list(period, number + 1)));
        }

        buttons.add(new Choice("Період", this::periods));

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

        Integer previous = session.messageId;
        periodList = true;
        session.show(notice + text, buttons.toArray(Choice[]::new));
        session.registerList(previous);
        days = period;
        page = number;
    }
}
