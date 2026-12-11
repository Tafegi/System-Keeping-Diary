package com.diary.service;

import com.diary.domain.Folder;
import com.diary.domain.Folder.Contents;
import com.diary.domain.Folder.Item;
import com.diary.domain.Folder.Listing;
import com.diary.repository.FolderRepository;

import java.util.List;

/** Операції з деревом папок одного власника. */
public final class FolderService {
    private static final int MAX_NAME_LENGTH = 64;
    private final FolderRepository repository;

    /**
     * Підключає сховище папок, якому сервіс передає операції після перевірки вхідних даних.
     *
     * @param repository репозиторій операцій із папками
     */
    public FolderService(FolderRepository repository) {
        this.repository = repository;
    }

    /**
     * Прибирає зовнішні пробільні символи й перевіряє, що назва непорожня, не містить керівних символів або
     * роздільників рядків і вкладається у 64 одиниці UTF-16.
     *
     * @param value рядок назви до нормалізації; очікується ненульове значення
     * @return нормалізована назва після видалення зовнішніх пропусків
     * @throws IllegalArgumentException якщо нормалізована назва не відповідає обмеженням
     * @throws NullPointerException якщо назва дорівнює {@code null}
     */
    private static String validName(String value) {
        String name = value.strip();
        if (name.isBlank() || name.length() > MAX_NAME_LENGTH || name.codePoints().anyMatch(Character::isISOControl)
                || name.contains("\u2028") || name.contains("\u2029")) {
            throw new IllegalArgumentException("Введи назву папки одним рядком до 64 символів.");
        }
        return name;
    }

    /**
     * Читає шлях від кореневої папки до вибраної, включно з нею, у межах дерева власника.
     *
     * @param user ідентифікатор власника даних
     * @param folder ідентифікатор папки
     * @return послідовність папок від кореня до запитаної папки включно
     * @throws IllegalArgumentException якщо папку не знайдено для цього власника
     */
    public List<Folder> path(long user, long folder) {
        return repository.path(user, folder);
    }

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
    public List<Item> page(long user, Long parent, Listing listing, long offset, int limit) {
        return repository.page(user, parent, listing, offset, limit);
    }

    /**
     * Перевіряє й нормалізує назву. Створює папку на верхньому рівні або всередині доступної батьківської
     * папки.
     *
     * @param user ідентифікатор власника даних
     * @param parent ідентифікатор батьківської папки або {@code null} для верхнього рівня
     * @param name назва, яку ввів користувач
     * @return згенерований базою ідентифікатор нової папки
     * @throws IllegalArgumentException якщо вказана батьківська папка недоступна або назва невалідна
     */
    public long create(long user, Long parent, String name) {
        return repository.create(user, parent, validName(name));
    }

    /**
     * Перевіряє й нормалізує назву. Замінює назву папки власника, не змінюючи її місце та вміст.
     *
     * @param user ідентифікатор власника даних
     * @param folder ідентифікатор папки
     * @param name назва, яку ввів користувач
     * @throws IllegalArgumentException якщо папка недоступна цьому власнику або назва невалідна
     */
    public void rename(long user, long folder, String name) {
        repository.rename(user, folder, validName(name));
    }

    /**
     * Підраховує прямі записи та підпапки; онуки та глибші рівні не входять до результату.
     *
     * @param user ідентифікатор власника даних
     * @param folder ідентифікатор папки
     * @return кількість прямих записів і прямих підпапок
     * @throws IllegalArgumentException якщо папка недоступна цьому власнику
     */
    public Contents contents(long user, long folder) {
        return repository.contents(user, folder);
    }

    /**
     * Видаляє папку й у тій самій транзакції переносить її прямі записи та підпапки на рівень вище. Решта
     * структури підпапок зберігається.
     *
     * @param user ідентифікатор власника даних
     * @param folder ідентифікатор папки
     * @return ідентифікатор батьківської папки або {@code null} після видалення папки верхнього рівня
     * @throws IllegalArgumentException якщо папка недоступна цьому власнику
     */
    public Long deleteAndPromote(long user, long folder) {
        return repository.deleteAndPromote(user, folder);
    }

    /**
     * Змінює папку власного запису, перевіряючи належність запису та папки призначення тому самому
     * користувачу.
     *
     * @param user ідентифікатор власника даних
     * @param entry ідентифікатор запису
     * @param destination ідентифікатор папки призначення або {@code null} для запису без папки
     * @throws IllegalArgumentException якщо запис або вказана папка призначення недоступні
     */
    public void moveEntry(long user, long entry, Long destination) {
        repository.moveEntry(user, entry, destination);
    }
}
