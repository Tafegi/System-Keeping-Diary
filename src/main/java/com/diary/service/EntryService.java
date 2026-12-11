package com.diary.service;

import com.diary.domain.DiaryEntry;
import com.diary.repository.EntryRepository;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.time.LocalDate;

/**
 * Створює записи щоденника та надає доступ до записів указаного користувача.
 * Для збереження й пошуку використовує {@link EntryRepository}, а дату
 * й час створення визначає за переданим {@link Clock}.
 */
public class EntryService {

    private final EntryRepository repository;
    /** Часовий пояс календаря й показу часу змін у Telegram. */
    public static final java.time.ZoneId DIARY_ZONE = java.time.ZoneId.of("Europe/Kyiv");
    private final Clock clock;

    /**
     * Створює сервіс із заданим репозиторієм і джерелом часу.
     *
     * @param repository репозиторій для збереження та читання записів
     * @param clock годинник, який визначає поточний час і часовий пояс
     */
    public EntryService(EntryRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /**
     * Створює та зберігає запис щоденника для вказаного користувача.
     * Дату запису та час створення визначає за одним показом годинника.
     *
     * @param userId ідентифікатор власника запису
     * @param title заголовок запису
     * @param content повний текст запису
     * @return збережений запис з ідентифікатором, поверненим репозиторієм
     * @throws IllegalArgumentException якщо ідентифікатор власника недодатний,
     *         заголовок перевищує допустиму довжину або заголовок чи текст
     *         дорівнює {@code null}, порожній чи містить лише пропуски
     */
    public DiaryEntry createEntry(long userId, String title, String content) {
        return createEntry(userId, title, content, null);
    }

    /**
     * Saves both the entry and its destination in one insert.
     * <p>
     * Дата і час створення беруться з одного показу переданого годинника. Папка передається в той самий запис
     * у БД, а не призначається наступним оновленням.
     *
     * @param userId ідентифікатор власника запису
     * @param title заголовок запису
     * @param content повний текст запису, який потрібно зберегти
     * @param folderId ідентифікатор папки або {@code null}, якщо запис без папки
     * @return збережений запис з ідентифікатором, який повернув репозиторій
     * @throws IllegalArgumentException якщо дані запису не проходять перевірку моделі
     */
    public DiaryEntry createEntry(long userId, String title, String content, Long folderId) {
        LocalDateTime now = LocalDateTime.now(clock);
        DiaryEntry entry = new DiaryEntry.Builder()
                .userId(userId)
                .folderId(folderId)
                .title(title)
                .content(content)
                .date(now.toLocalDate())
                .createdAt(now)
                .build();
        return repository.add(entry);
    }

    /**
     * Шукає запис за його ідентифікатором серед записів указаного власника.
     *
     * @param id ідентифікатор запису
     * @param userId ідентифікатор власника
     * @return знайдений запис або {@link Optional#empty()}, якщо запису немає
     *         чи він належить іншому користувачу
     */
    public Optional<DiaryEntry> findById(long id, long userId) {
        return repository.findById(id, userId);
    }

    /**
     * Повертає всі записи користувача в порядку від найновішої дати до найстарішої.
     * Для записів з однаковою датою першим іде запис із більшим ідентифікатором.
     *
     * @param userId ідентифікатор власника записів
     * @return впорядкований список або порожній список, якщо користувач ще не має записів
     */
    public List<DiaryEntry> findAllByUserId(long userId) {
        return repository.findAllByUserId(userId);
    }

    /**
     * Перевіряє дані й замінює назву та опис власного запису.
     *
     * @param id ідентифікатор запису
     * @param userId ідентифікатор власника
     * @param title нова назва запису
     * @param content новий опис запису
     * @return {@code true}, якщо операцію виконано для власного запису; інакше {@code false}
     * @throws IllegalArgumentException якщо назва чи опис не проходять перевірку
     */
    public boolean updateEntry(long id, long userId, String title, String content) {
        DiaryEntry.validateText(title, content);
        return repository.update(id, userId, title, content);
    }

    /**
     * Видаляє лише запис, що належить указаному власнику.
     *
     * @param id ідентифікатор запису
     * @param userId ідентифікатор власника
     * @return {@code true}, якщо операцію виконано для власного запису; інакше {@code false}
     */
    public boolean deleteEntry(long id, long userId) {
        return repository.delete(id, userId);
    }

    /**
     * Завантажує сторінку записів за останні календарні дні, включно із сьогодні.
     *
     * @param userId ідентифікатор власника
     * @param days кількість днів або {@code 0} для всього часу
     * @param offset кількість записів, які слід пропустити
     * @param limit максимальна кількість записів
     * @return сторінка записів від нових до старих або порожній список
     * @throws IllegalArgumentException якщо дні або зміщення від’ємні чи ліміт недодатний
     */
    public List<DiaryEntry> findPage(long userId, int days, long offset, int limit) {
        if (days < 0 || offset < 0 || limit <= 0) {
            throw new IllegalArgumentException("Некоректні межі сторінки.");
        }

        var today = LocalDate.now(clock);
        var from = days == 0 ? null : today.minusDays(days - 1L);

        return repository.findPage(userId, from, days == 0 ? null : today, offset, limit);
    }

    /**
     * Перевіряє і змінює однорядкову назву, не зачіпаючи опис.
     *
     * @param id ідентифікатор запису
     * @param userId ідентифікатор власника
     * @param title нова назва запису
     * @return {@code true}, якщо операцію виконано для власного запису; інакше {@code false}
     * @throws IllegalArgumentException якщо назва порожня, багаторядкова або задовга
     */
    public boolean rename(long id, long userId, String title) {
        if (title == null || title.isBlank() || title.lines().count() != 1
                || title.length() > DiaryEntry.MAX_TITLE_LENGTH) {
            throw new IllegalArgumentException(
                    "Введи назву одним рядком до "
                            + DiaryEntry.MAX_TITLE_LENGTH + " символів."
            );
        }

        return repository.rename(id, userId, title);
    }

    /**
     * Перевіряє і змінює опис, не зачіпаючи назву.
     *
     * @param id ідентифікатор запису
     * @param userId ідентифікатор власника
     * @param content новий опис запису
     * @return {@code true}, якщо операцію виконано для власного запису; інакше {@code false}
     * @throws IllegalArgumentException якщо опис відсутній або порожній
     */
    public boolean changeContent(long id, long userId, String content) {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("Опис не може бути порожнім.");
        }

        return repository.changeContent(id, userId, content);
    }
}