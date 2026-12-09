package com.diary.repository;

import com.diary.domain.DiaryEntry;

import java.util.List;
import java.util.Optional;
import java.time.LocalDate;

/**
 * Визначає операції збереження та читання записів щоденника.
 * Під час читання ідентифікатор користувача обмежує результат його записами.
 */
public interface EntryRepository {

    /**
     * Зберігає новий запис щоденника.
     *
     * @param diaryEntry запис для збереження
     * @return запис з ідентифікатором, призначеним під час збереження
     */
    DiaryEntry add(DiaryEntry diaryEntry);

    /**
     * Шукає запис за його ідентифікатором серед записів указаного власника.
     *
     * @param id ідентифікатор запису
     * @param userId ідентифікатор власника
     * @return знайдений запис або {@link Optional#empty()}, якщо запису немає
     *         чи він належить іншому користувачу
     */
    Optional<DiaryEntry> findById(long id, long userId);

    /**
     * Повертає всі записи користувача від найновішої дати до найстарішої.
     * Серед записів з однаковою датою першим іде запис із більшим ідентифікатором.
     *
     * @param userId ідентифікатор власника записів
     * @return впорядкований список або порожній список, якщо записів немає
     */
    List<DiaryEntry> findAllByUserId(long userId);

    /**
     * Оновлює назву й опис. Момент редагування змінюється лише за інших значень.
     *
     * @param id ідентифікатор запису
     * @param userId ідентифікатор власника
     * @param title нова назва запису
     * @param content новий опис запису
     * @return {@code true}, якщо операцію виконано для власного запису; інакше {@code false}
     */
    boolean update(long id, long userId, String title, String content);

    /**
     * Видаляє власний запис.
     *
     * @param id ідентифікатор запису
     * @param userId ідентифікатор власника
     * @return {@code true}, якщо операцію виконано для власного запису; інакше {@code false}
     */
    boolean delete(long id, long userId);

    /**
     * Повертає сторінку за спаданням дати, за однакової дати за спаданням ID.
     *
     * @param userId ідентифікатор власника
     * @param from початкова дата включно або {@code null} разом із {@code to}, щоб вибрати весь час
     * @param to кінцева дата включно або {@code null} разом із {@code from}
     * @param offset кількість записів, які слід пропустити
     * @param limit максимальна кількість записів
     * @return сторінка записів від нових до старих або порожній список
     */
    List<DiaryEntry> findPage(long userId, LocalDate from, LocalDate to,
                              long offset, int limit);

    /**
     * Оновлює лише назву власного запису; незмінна назва не змінює момент редагування.
     *
     * @param id ідентифікатор запису
     * @param userId ідентифікатор власника
     * @param title нова назва запису
     * @return {@code true}, якщо операцію виконано для власного запису; інакше {@code false}
     */
    boolean rename(long id, long userId, String title);

    /**
     * Оновлює лише опис власного запису; незмінний опис не змінює момент редагування.
     *
     * @param id ідентифікатор запису
     * @param userId ідентифікатор власника
     * @param content новий опис запису
     * @return {@code true}, якщо операцію виконано для власного запису; інакше {@code false}
     */
    boolean changeContent(long id, long userId, String content);
}