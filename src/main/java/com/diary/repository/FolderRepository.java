package com.diary.repository;

import com.diary.domain.Folder;
import com.diary.domain.Folder.Contents;
import com.diary.domain.Folder.Item;
import com.diary.domain.Folder.Listing;

import java.util.List;

/** Operations on one owner's folder tree. A null parent denotes its root. */
public interface FolderRepository {
    /**
     * Читає шлях від кореневої папки до вибраної, включно з нею, у межах дерева власника.
     *
     * @param user ідентифікатор власника даних
     * @param folder ідентифікатор папки
     * @return послідовність папок від кореня до запитаної папки включно
     * @throws IllegalArgumentException якщо папку не знайдено для цього власника
     */
    List<Folder> path(long user, long folder);
    /**
     * Читає сторінку безпосередніх дочірніх елементів. Для змішаного режиму папки передують записам; вкладені
     * рівні не обходяться.
     *
     * @param user ідентифікатор власника даних
     * @param parent ідентифікатор батьківської папки або {@code null} для верхнього рівня
     * @param listing режим вибірки: папки, записи або обидва типи
     * @param offset кількість елементів, які потрібно пропустити перед початком сторінки
     * @param limit максимальна кількість елементів у результаті
     * @return сторінка елементів; якщо за зміщенням нічого немає, повертається порожній список
     */
    List<Item> page(long user, Long parent, Listing listing, long offset, int limit);
    /**
     * Створює папку на верхньому рівні або всередині доступної батьківської папки.
     *
     * @param user ідентифікатор власника даних
     * @param parent ідентифікатор батьківської папки або {@code null} для верхнього рівня
     * @param name назва, яку ввів користувач
     * @return згенерований базою ідентифікатор нової папки
     * @throws IllegalArgumentException якщо вказана батьківська папка недоступна
     */
    long create(long user, Long parent, String name);
    /**
     * Замінює назву папки власника, не змінюючи її місце та вміст.
     *
     * @param user ідентифікатор власника даних
     * @param folder ідентифікатор папки
     * @param name назва, яку ввів користувач
     * @throws IllegalArgumentException якщо папка недоступна цьому власнику
     */
    void rename(long user, long folder, String name);
    /**
     * Підраховує прямі записи та підпапки; онуки та глибші рівні не входять до результату.
     *
     * @param user ідентифікатор власника даних
     * @param folder ідентифікатор папки
     * @return кількість прямих записів і прямих підпапок
     * @throws IllegalArgumentException якщо папка недоступна цьому власнику
     */
    Contents contents(long user, long folder);
    /**
     * Видаляє папку й у тій самій транзакції переносить її прямі записи та підпапки на рівень вище. Решта
     * структури підпапок зберігається.
     *
     * @param user ідентифікатор власника даних
     * @param folder ідентифікатор папки
     * @return ідентифікатор батьківської папки або {@code null} після видалення папки верхнього рівня
     * @throws IllegalArgumentException якщо папка недоступна цьому власнику
     */
    Long deleteAndPromote(long user, long folder);
    /**
     * Змінює папку власного запису, перевіряючи належність запису та папки призначення тому самому
     * користувачу.
     *
     * @param user ідентифікатор власника даних
     * @param entry ідентифікатор запису
     * @param destination ідентифікатор папки призначення або {@code null} для запису без папки
     * @throws IllegalArgumentException якщо запис або вказана папка призначення недоступні
     */
    void moveEntry(long user, long entry, Long destination);
}
