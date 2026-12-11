package com.diary.repository;

import com.diary.domain.Folder;
import com.diary.domain.Folder.Contents;
import com.diary.domain.Folder.Item;
import com.diary.domain.Folder.Listing;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

/** PostgreSQL adjacency list. Navigation reads ancestors or one page of direct children. */
public final class JdbcFolderRepository implements FolderRepository {
    private final DatabaseConnection database;

    /**
     * Підключає джерело JDBC-з’єднань для операцій із деревом папок.
     *
     * @param database джерело JDBC-з’єднань
     */
    public JdbcFolderRepository(DatabaseConnection database) {
        this.database = database;
    }

    /**
     * Одна JDBC-операція на з’єднанні, яке надає репозиторій.
     *
     * @param <T> тип результату операції
     */
    @FunctionalInterface
    private interface Work<T> {
        /**
         * Виконує одну операцію на вже відкритому JDBC-з’єднанні, не беручи на себе його закриття.
         *
         * @param connection відкрите JDBC-з’єднання для операції
         * @return результат операції або {@code null}, якщо значення немає
         * @throws SQLException якщо JDBC-операцію не вдалося виконати
         */
        T run(Connection connection) throws SQLException;
    }

    /**
     * Відкриває одне з’єднання, виконує операцію та закриває з’єднання незалежно від результату. Помилки JDBC
     * перетворює на виняток репозиторію.
     *
     * @param <T> тип результату переданої JDBC-операції
     * @param work операція, якій передається JDBC-з’єднання
     * @return результат JDBC-операції
     * @throws RepositoryException якщо відкриття, виконання або закриття JDBC-з’єднання завершилося помилкою
     */
    private <T> T withConnection(Work<T> work) {
        try (var connection = database.getConnection()) {
            return work.run(connection);
        } catch (SQLException error) {
            throw new RepositoryException("Folder operation failed", error);
        }
    }

    /**
     * Створює однаковий виняток для відсутньої або недоступної папки, не розкриваючи її власника.
     *
     * @return виняток із повідомленням, придатним для показу користувачу
     */
    private static IllegalArgumentException missing() {
        return new IllegalArgumentException("Папка вже недоступна.");
    }

    /**
     * Передає ID або SQL NULL як BIGINT, щоб тип параметра не залежав від JDBC-драйвера.
     *
     * @param statement підготовлений SQL-запит
     * @param index індекс параметра JDBC, відлічуваний від 1
     * @param id ідентифікатор або {@code null}, який передається як SQL NULL типу BIGINT
     * @throws SQLException якщо драйвер не зміг установити параметр
     */
    private static void bindId(PreparedStatement statement, int index, Long id) throws SQLException {
        statement.setObject(index, id, Types.BIGINT);
    }

    /**
     * Читає шлях від кореневої папки до вибраної, включно з нею, у межах дерева власника.
     *
     * @param user ідентифікатор власника даних
     * @param folder ідентифікатор папки
     * @return послідовність папок від кореня до запитаної папки включно
     * @throws IllegalArgumentException якщо папку не знайдено для цього власника
     * @throws RepositoryException якщо JDBC-операція завершилася помилкою
     */
    @Override
    public List<Folder> path(long user, long folder) {
        String sql = """
                WITH RECURSIVE ancestors(id, parent_id, name, depth) AS (
                    SELECT id, parent_id, name, 0 FROM diary_folder WHERE user_id = ? AND id = ?
                    UNION ALL
                    SELECT f.id, f.parent_id, f.name, a.depth + 1 FROM diary_folder f
                    JOIN ancestors a ON f.id = a.parent_id
                )
                SELECT id, parent_id, name FROM ancestors ORDER BY depth DESC
                """;
        return withConnection(connection -> {
            try (var statement = connection.prepareStatement(sql)) {
                statement.setLong(1, user);
                statement.setLong(2, folder);
                List<Folder> path = new ArrayList<>();
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        path.add(new Folder(rows.getLong(1), rows.getObject(2, Long.class), rows.getString(3)));
                    }
                }
                if (path.isEmpty()) throw missing();
                return path;
            }
        });
    }

    /**
     * Читає сторінку безпосередніх дочірніх елементів. Для змішаного режиму папки передують записам; вкладені
     * рівні не обходяться. SQL використовує стабільне сортування та LIMIT/OFFSET.
     *
     * @param user ідентифікатор власника даних
     * @param parent ідентифікатор батьківської папки або {@code null} для верхнього рівня
     * @param listing режим вибірки: папки, записи або обидва типи
     * @param offset кількість елементів, які потрібно пропустити перед початком сторінки
     * @param limit максимальна кількість елементів у результаті
     * @return сторінка елементів; якщо за зміщенням нічого немає, повертається порожній список
     * @throws RepositoryException якщо JDBC-вибірка завершилася помилкою
     */
    @Override
    public List<Item> page(long user, Long parent, Listing listing, long offset, int limit) {
        String match = parent == null ? " IS NULL" : " = ?";
        String folders = "SELECT id, name, CAST(NULL AS DATE) AS item_date, 0 AS kind, name AS sort_name,"
                + " CAST(NULL AS TIMESTAMP) AS stamp FROM diary_folder WHERE user_id = ? AND parent_id" + match;
        String entries = "SELECT id, title AS name, CAST(created_at AS DATE) AS item_date, 1 AS kind,"
                + " CAST(NULL AS VARCHAR) AS sort_name, created_at AS stamp FROM entry WHERE user_id = ? AND folder_id" + match;
        String select = switch (listing) {
            case FOLDERS -> folders;
            case ENTRIES -> entries;
            case BOTH -> folders + " UNION ALL " + entries;
        };
        return withConnection(connection -> {
            String sql = select + " ORDER BY kind, sort_name, stamp DESC, id DESC LIMIT ? OFFSET ?";
            try (var statement = connection.prepareStatement(sql)) {
                int index = 1;
                for (int source = 0; source < (listing == Listing.BOTH ? 2 : 1); source++) {
                    statement.setLong(index++, user);
                    if (parent != null) statement.setLong(index++, parent);
                }
                statement.setInt(index++, limit);
                statement.setLong(index, offset);
                List<Item> items = new ArrayList<>();
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        items.add(new Item(rows.getLong(1), rows.getString(2), rows.getObject(3, java.time.LocalDate.class)));
                    }
                }
                return items;
            }
        });
    }

    /**
     * Створює папку на верхньому рівні або всередині доступної батьківської папки.
     *
     * @param user ідентифікатор власника даних
     * @param parent ідентифікатор батьківської папки або {@code null} для верхнього рівня
     * @param name назва, яку ввів користувач
     * @return згенерований базою ідентифікатор нової папки
     * @throws IllegalArgumentException якщо вказана батьківська папка недоступна
     * @throws RepositoryException якщо JDBC-операція завершилася помилкою
     */
    @Override
    public long create(long user, Long parent, String name) {
        return withConnection(connection -> {
            String sql = "INSERT INTO diary_folder(user_id, parent_id, name) SELECT ?, CAST(? AS BIGINT), ?"
                    + " WHERE CAST(? AS BIGINT) IS NULL OR EXISTS (SELECT 1 FROM diary_folder WHERE user_id = ? AND id = ?)";
            try (var statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                statement.setLong(1, user);
                bindId(statement, 2, parent);
                statement.setString(3, name);
                bindId(statement, 4, parent);
                statement.setLong(5, user);
                bindId(statement, 6, parent);
                if (statement.executeUpdate() != 1) throw missing();
                try (var keys = statement.getGeneratedKeys()) {
                    if (!keys.next()) throw new SQLException("Missing generated folder ID");
                    return keys.getLong(1);
                }
            }
        });
    }

    /**
     * Замінює назву папки власника, не змінюючи її місце та вміст.
     *
     * @param user ідентифікатор власника даних
     * @param folder ідентифікатор папки
     * @param name назва, яку ввів користувач
     * @throws IllegalArgumentException якщо папка недоступна цьому власнику
     * @throws RepositoryException якщо JDBC-операція завершилася помилкою
     */
    @Override
    public void rename(long user, long folder, String name) {
        withConnection(connection -> {
            try (var statement = connection.prepareStatement("UPDATE diary_folder SET name = ? WHERE user_id = ? AND id = ?")) {
                statement.setString(1, name);
                statement.setLong(2, user);
                statement.setLong(3, folder);
                if (statement.executeUpdate() != 1) throw missing();
                return null;
            }
        });
    }

    /**
     * Підраховує прямі записи та підпапки; онуки та глибші рівні не входять до результату.
     *
     * @param user ідентифікатор власника даних
     * @param folder ідентифікатор папки
     * @return кількість прямих записів і прямих підпапок
     * @throws IllegalArgumentException якщо папка недоступна цьому власнику
     * @throws RepositoryException якщо JDBC-операція завершилася помилкою
     */
    @Override
    public Contents contents(long user, long folder) {
        return withConnection(connection -> {
            String sql = """
                    SELECT (SELECT COUNT(*) FROM entry WHERE user_id = f.user_id AND folder_id = f.id),
                           (SELECT COUNT(*) FROM diary_folder WHERE user_id = f.user_id AND parent_id = f.id)
                    FROM diary_folder f WHERE f.user_id = ? AND f.id = ?
                    """;
            try (var statement = connection.prepareStatement(sql)) {
                statement.setLong(1, user);
                statement.setLong(2, folder);
                try (var rows = statement.executeQuery()) {
                    if (!rows.next()) throw missing();
                    return new Contents(rows.getLong(1), rows.getLong(2));
                }
            }
        });
    }

    /**
     * Видаляє папку й у тій самій транзакції переносить її прямі записи та підпапки на рівень вище. Решта
     * структури підпапок зберігається. Блокує рядок папки перед перенесенням і відкочує зміни в разі помилки.
     *
     * @param user ідентифікатор власника даних
     * @param folder ідентифікатор папки
     * @return ідентифікатор батьківської папки або {@code null} після видалення папки верхнього рівня
     * @throws IllegalArgumentException якщо папка недоступна цьому власнику
     * @throws RepositoryException якщо JDBC-операція завершилася помилкою
     */
    @Override
    public Long deleteAndPromote(long user, long folder) {
        return withConnection(connection -> {
            connection.setAutoCommit(false);
            try {
                Long parent;
                try (var lock = connection.prepareStatement("SELECT parent_id FROM diary_folder WHERE user_id = ? AND id = ? FOR UPDATE")) {
                    lock.setLong(1, user);
                    lock.setLong(2, folder);
                    try (ResultSet row = lock.executeQuery()) {
                        if (!row.next()) throw missing();
                        parent = row.getObject(1, Long.class);
                    }
                }
                promote(connection, "UPDATE entry SET folder_id = ? WHERE user_id = ? AND folder_id = ?", parent, user, folder);
                promote(connection, "UPDATE diary_folder SET parent_id = ? WHERE user_id = ? AND parent_id = ?", parent, user, folder);
                try (var delete = connection.prepareStatement("DELETE FROM diary_folder WHERE user_id = ? AND id = ?")) {
                    delete.setLong(1, user);
                    delete.setLong(2, folder);
                    delete.executeUpdate();
                }
                connection.commit();
                return parent;
            } catch (SQLException | RuntimeException error) {
                connection.rollback();
                throw error;
            }
        });
    }

    /**
     * Оновлює в межах відкритої транзакції лише прямих нащадків видалюваної папки цього власника. Не виконує
     * самостійний commit.
     *
     * @param connection відкрите JDBC-з’єднання для операції
     * @param sql SQL перенесення прямих нащадків: новий батько, власник, попередній батько
     * @param parent ідентифікатор нового батька або {@code null} для перенесення на верхній рівень
     * @param user ідентифікатор власника даних
     * @param folder ідентифікатор видалюваної батьківської папки
     * @throws SQLException якщо драйвер відхилив перенесення прямих нащадків
     */
    private static void promote(Connection connection, String sql, Long parent, long user, long folder) throws SQLException {
        try (var statement = connection.prepareStatement(sql)) {
            bindId(statement, 1, parent);
            statement.setLong(2, user);
            statement.setLong(3, folder);
            statement.executeUpdate();
        }
    }

    /**
     * Змінює папку власного запису, перевіряючи належність запису та папки призначення тому самому
     * користувачу.
     *
     * @param user ідентифікатор власника даних
     * @param entry ідентифікатор запису
     * @param destination ідентифікатор папки призначення або {@code null} для запису без папки
     * @throws IllegalArgumentException якщо запис або вказана папка призначення недоступні
     * @throws RepositoryException якщо JDBC-операція завершилася помилкою
     */
    @Override
    public void moveEntry(long user, long entry, Long destination) {
        withConnection(connection -> {
            String sql = """
                    UPDATE entry SET folder_id = ? WHERE user_id = ? AND id = ?
                    AND (CAST(? AS BIGINT) IS NULL OR EXISTS (SELECT 1 FROM diary_folder WHERE user_id = ? AND id = ?))
                    """;
            try (var statement = connection.prepareStatement(sql)) {
                bindId(statement, 1, destination);
                statement.setLong(2, user);
                statement.setLong(3, entry);
                bindId(statement, 4, destination);
                statement.setLong(5, user);
                bindId(statement, 6, destination);
                if (statement.executeUpdate() != 1) throw new IllegalArgumentException("Запис або папка вже недоступні.");
                return null;
            }
        });
    }
}
