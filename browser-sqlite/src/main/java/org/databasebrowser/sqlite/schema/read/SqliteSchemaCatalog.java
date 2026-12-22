package org.databasebrowser.sqlite.schema.read;

import static org.databasebrowser.sqlite.sql.SqliteIdentifiers.quoteIdentifier;
import static org.databasebrowser.sqlite.sql.SqliteIdentifiers.sameIdentifier;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import org.databasebrowser.core.domain.Trigger;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.schema.ObjectKind;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;
import org.databasebrowser.sqlite.jdbc.SqliteErrors;
import org.databasebrowser.sqlite.sql.SqliteTokenizer;

import org.jspecify.annotations.Nullable;
import org.sqlite.SQLiteConnection;
import org.sqlite.SQLiteErrorCode;

public final class SqliteSchemaCatalog {

    public static final String MAIN = "main";
    public static final String TEMP = "temp";

    record Definition(String namespace, ObjectKind kind, String name, String owner, @Nullable String sql) {

        boolean relation() {
            return kind == ObjectKind.TABLE || kind == ObjectKind.VIEW;
        }

        SchemaObjectRef indexOwner() {
            return new SchemaObjectRef(namespace, ObjectKind.TABLE, owner);
        }

        SchemaObjectRef reference() {
            return new SchemaObjectRef(namespace, kind, name);
        }
    }

    private record NamespaceVersion(String name, String file, long schema, long data) {}

    private record Snapshot(Object generation, List<NamespaceVersion> databases, long tempSchema, long changes) {}

    public record DatabaseFile(String name, String file) {}

    private final SQLiteConnection connection;
    // Версии и пути могут совпадать у разных сессий и при повторном ATTACH под тем же именем.
    private Object generation = new Object();

    public void attachmentsChanged() {
        generation = new Object();
    }

    public SqliteSchemaCatalog(SQLiteConnection connection) {
        this.connection = connection;
    }

    public static boolean isAttached(String namespace) {
        return !MAIN.equals(namespace) && !TEMP.equals(namespace);
    }

    Object schemaVersion() {
        return snapshot(false);
    }

    public Object databaseVersion() {
        return snapshot(true);
    }

    private Snapshot snapshot(boolean includeData) {
        try {
            List<NamespaceVersion> versions = new ArrayList<>();

            // Пустая temp может впервые появиться при компиляции RENAME.
            long tempSchema = 0;

            for (var database : databases()) {
                String namespace = quoteIdentifier(database.name());
                long schema = pragma(namespace + ".schema_version");

                if (sameIdentifier(database.name(), TEMP)) {
                    tempSchema = schema;
                } else {
                    long data = includeData ? pragma(namespace + ".data_version") : 0;
                    versions.add(new NamespaceVersion(database.name(), database.file(), schema, data));
                }
            }

            long changes = includeData ? connection.getDatabase().total_changes() : 0;

            return new Snapshot(generation, List.copyOf(versions), tempSchema, changes);
        } catch (SQLException e) {
            throw SqliteErrors.sqlFailure(e);
        }
    }

    public List<DatabaseFile> databases() throws SQLException {
        List<DatabaseFile> databases = new ArrayList<>();

        try (var statement = connection.createStatement(); var rows = statement.executeQuery("PRAGMA database_list")) {
            while (rows.next()) {
                databases.add(new DatabaseFile(rows.getString("name"), Objects.toString(rows.getString("file"), "")));
            }
        }

        return databases;
    }

    public long pragma(String name) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("PRAGMA " + name)) {
            if (!rows.next()) {
                throw new SQLException("Missing PRAGMA value");
            }

            return rows.getLong(1);
        }
    }

    /** Индекс с выражением не может служить родительским ключом внешней ссылки. */
    public List<String> indexKey(String namespace, String name) throws SQLException {
        var columns = new ArrayList<String>();
        try (var query = pragma("SELECT name FROM pragma_index_info(?, ?) ORDER BY seqno", name, namespace);
             var rows = query.executeQuery()) {
            while (rows.next()) {
                String column = rows.getString(1);
                if (column == null) {
                    return List.of();
                }
                columns.add(column);
            }
        }
        return List.copyOf(columns);
    }

    public boolean hasViewTriggers(String namespace, String name) {
        try {
            if (hasLocalTriggers(namespace, name)) {
                return true;
            }

            if (sameIdentifier(namespace, TEMP)) {
                return false;
            }

            try (var statement = connection.prepareStatement("""
                SELECT sql FROM temp.sqlite_schema
                WHERE type = 'trigger' AND tbl_name = ? COLLATE NOCASE
                """)) {
                statement.setString(1, name);

                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        var owner = new SqliteSchemaSql(rows.getString(1)).triggerOwnerNamespace();

                        if (owner == null || sameIdentifier(owner, namespace)) {
                            return true;
                        }
                    }
                }
            }

            return false;
        } catch (SQLException e) {
            throw SqliteErrors.sqlFailure(e);
        }
    }

    private boolean hasLocalTriggers(String namespace, String name) throws SQLException {
        try (var statement = connection.prepareStatement("""
            SELECT 1 FROM %s.sqlite_schema
            WHERE type = 'trigger' AND tbl_name = ? COLLATE NOCASE LIMIT 1
            """.formatted(quoteIdentifier(namespace)))) {
            statement.setString(1, name);

            try (var rows = statement.executeQuery()) {
                return rows.next();
            }
        }
    }

    List<Definition> definitions(String namespace) throws SQLException {
        String sql = """
            SELECT type, name, tbl_name, sql
            FROM %s.sqlite_schema AS entry
            WHERE (substr(name, 1, length('sqlite_')) <> 'sqlite_' OR (type = 'index' AND sql IS NULL))
              AND NOT EXISTS (SELECT 1 FROM pragma_table_list
                WHERE "schema" = ? AND type = 'shadow' AND name = entry.tbl_name)
            ORDER BY type, name
            """.formatted(quoteIdentifier(namespace));
        List<Definition> result = new ArrayList<>();

        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, namespace);

            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    var kind = ObjectKind.valueOf(rows.getString("type").toUpperCase(Locale.ROOT));
                    result.add(new Definition(
                        namespace,
                        kind,
                        rows.getString("name"),
                        rows.getString("tbl_name"),
                        rows.getString("sql")
                    ));
                }
            }
        }

        return result;
    }

    View readView(Definition definition, List<Trigger> triggers) throws SQLException {
        String source = definition.sql();
        String query = source == null ? "" : SqliteTokenizer.afterKeyword(source, "AS").orElse("");
        List<String> columns = new ArrayList<>();

        try (var statement = pragma("""
            SELECT name FROM pragma_table_xinfo(?, ?) ORDER BY cid
            """, definition.name(), definition.namespace()); var rows = statement.executeQuery()) {
            while (rows.next()) {
                columns.add(rows.getString("name"));
            }
        } catch (SQLException e) {
            if (SqliteErrors.primaryCode(e) != SQLiteErrorCode.SQLITE_ERROR) {
                throw e;
            }

            // SQLite разрешает представления со ссылками на отсутствующие объекты.
        }

        return new View(definition.name(), query, columns, triggers, source);
    }

    PreparedStatement pragma(String sql, String name, String namespace) throws SQLException {
        var statement = connection.prepareStatement(sql);

        try {
            statement.setString(1, name);
            statement.setString(2, namespace);

            return statement;
        } catch (SQLException e) {
            try {
                statement.close();
            } catch (SQLException cleanup) {
                e.addSuppressed(cleanup);
            }

            throw e;
        }
    }
}
