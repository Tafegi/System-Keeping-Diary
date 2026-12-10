package com.diary.repository;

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

    public JdbcFolderRepository(DatabaseConnection database) {
        this.database = database;
    }

    @FunctionalInterface
    private interface Work<T> {
        T run(Connection connection) throws SQLException;
    }

    private <T> T withConnection(Work<T> work) {
        try (var connection = database.getConnection()) {
            return work.run(connection);
        } catch (SQLException error) {
            throw new RepositoryException("Folder operation failed", error);
        }
    }

    private static IllegalArgumentException missing() {
        return new IllegalArgumentException("Папка вже недоступна.");
    }

    private static void bindId(PreparedStatement statement, int index, Long id) throws SQLException {
        statement.setObject(index, id, Types.BIGINT);
    }

    private static String validName(String value) {
        String name = value.strip();
        if (name.isBlank() || name.length() > 64 || name.codePoints().anyMatch(Character::isISOControl)
                || name.contains("\u2028") || name.contains("\u2029")) {
            throw new IllegalArgumentException("Введи назву папки одним рядком до 64 символів.");
        }
        return name;
    }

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

    @Override
    public long create(long user, Long parent, String name) {
        String title = validName(name);
        return withConnection(connection -> {
            String sql = "INSERT INTO diary_folder(user_id, parent_id, name) SELECT ?, CAST(? AS BIGINT), ?"
                    + " WHERE CAST(? AS BIGINT) IS NULL OR EXISTS (SELECT 1 FROM diary_folder WHERE user_id = ? AND id = ?)";
            try (var statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                statement.setLong(1, user);
                bindId(statement, 2, parent);
                statement.setString(3, title);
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

    @Override
    public void rename(long user, long folder, String name) {
        String title = validName(name);
        withConnection(connection -> {
            try (var statement = connection.prepareStatement("UPDATE diary_folder SET name = ? WHERE user_id = ? AND id = ?")) {
                statement.setString(1, title);
                statement.setLong(2, user);
                statement.setLong(3, folder);
                if (statement.executeUpdate() != 1) throw missing();
                return null;
            }
        });
    }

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

    private static void promote(Connection connection, String sql, Long parent, long user, long folder) throws SQLException {
        try (var statement = connection.prepareStatement(sql)) {
            bindId(statement, 1, parent);
            statement.setLong(2, user);
            statement.setLong(3, folder);
            statement.executeUpdate();
        }
    }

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
