package org.databasebrowser.sqlite.schema.change;

import static org.databasebrowser.sqlite.schema.change.SqliteConstraintChecks.qualified;
import static org.databasebrowser.sqlite.sql.SqliteIdentifiers.quoteIdentifier;
import static org.databasebrowser.sqlite.sql.SqliteIdentifiers.sameIdentifier;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;

import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Schema;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.columns.GeneratedValue;
import org.databasebrowser.core.domain.constraints.ColumnConstraintKind;
import org.databasebrowser.core.domain.constraints.ReferenceDetail;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.sqlite.sql.SqliteTokenizer;
import org.jspecify.annotations.Nullable;
import org.sqlite.SQLiteConnection;

final class SqliteTableRebuild {
    record Plan(String create, String copy, List<String> replace, List<String> warnings, String schema, String table,
        String originalSql, List<String> foreignKeys, String copyCheck, @Nullable String makeNullable, @Nullable String generatedColumn) {
        Plan {
            replace = List.copyOf(replace);
            warnings = List.copyOf(warnings);
            foreignKeys = List.copyOf(foreignKeys);
        }

        List<String> commands() {
            var commands = new ArrayList<>(List.of(create, copy));
            commands.addAll(replace);
            return commands;
        }

        void execute(SQLiteConnection connection) throws SQLException {
            // Повторно сверяем исходный DDL под блокировкой BEGIN IMMEDIATE до копирования строк.
            try (var query = connection.prepareStatement("SELECT sql FROM " + qualified(schema, "sqlite_schema")
                + " WHERE type='table' AND name=?")) {
                query.setString(1, table);
                try (var rows = query.executeQuery()) {
                    if (!rows.next() || !originalSql.equals(rows.getString(1))) throw stale();
                }
            }
            var db = connection.getDatabase();
            db.exec(create, false);
            db.exec(copy, false);
            if (new SqliteConstraintChecks(connection).exists(copyCheck)) {
                throw new InvalidInputException("Перенос " + table + " меняет или теряет значения. Проверьте тип столбца");
            }
            for (var command : replace) {
                db.exec(command, false);
            }
            if (makeNullable != null) {
                try (var query = connection.prepareStatement("""
                    SELECT "notnull" FROM pragma_table_xinfo(?, ?) WHERE name=? COLLATE NOCASE
                    """)) {
                    query.setString(1, table);
                    query.setString(2, schema);
                    query.setString(3, makeNullable);
                    try (var rows = query.executeQuery()) {
                        if (!rows.next() || rows.getBoolean(1)) {
                            throw new InvalidInputException("Нельзя снять NOT NULL с ключевого столбца " + makeNullable);
                        }
                    }
                }
            }
            for (var child : foreignKeys) {
                try (var statement = connection.createStatement();
                     var rows = statement.executeQuery("PRAGMA " + quoteIdentifier(schema)
                         + ".foreign_key_check(" + quoteIdentifier(child) + ")")) {
                    if (rows.next()) {
                        throw new InvalidInputException("После перестройки нарушен внешний ключ таблицы " + child);
                    }
                }
            }
        }
    }

    private final Connection connection;
    private final SqliteConstraintChecks checks;
    private final Schema schema;
    private final Table table;
    private final SqliteTableDefinition definition;
    private final String temporary = "dbbrowser_" + UUID.randomUUID().toString().replace("-", "");
    private final String target;
    private final String source;
    private final List<String> warnings = new ArrayList<>();
    private final boolean withoutRowId;
    private final boolean integerKey;

    SqliteTableRebuild(Connection connection, Database snapshot, String namespace, String name) throws SQLException {
        this.connection = connection;
        checks = new SqliteConstraintChecks(connection);
        schema = snapshot.schemas().stream().filter(s -> sameIdentifier(s.name(), namespace)).findFirst()
            .orElseThrow(SqliteTableRebuild::stale);
        table = schema.tables().stream().filter(t -> sameIdentifier(t.name(), name)).findFirst()
            .orElseThrow(SqliteTableRebuild::stale);
        definition = new SqliteTableDefinition(table.sourceSql());
        source = qualified(schema.name(), table.name());
        target = qualified(schema.name(), temporary);
        try (var query = connection.prepareStatement("""
            SELECT wr, NOT EXISTS (SELECT 1 FROM pragma_index_list(?, ?) WHERE origin='pk')
            FROM pragma_table_list(?) WHERE schema=? AND type='table'
            """)) {
            query.setString(1, table.name());
            query.setString(2, schema.name());
            query.setString(3, table.name());
            query.setString(4, schema.name());
            try (var rows = query.executeQuery()) {
                if (!rows.next()) throw stale();
                withoutRowId = rows.getBoolean(1);
                integerKey = !withoutRowId && rows.getBoolean(2) && !primaryKey().isEmpty();
            }
        }
        warnings.add("Таблица " + table.name() + " будет перестроена с переносом строк внутри транзакции");
    }

    private static ConflictException stale() {
        return new ConflictException("Структура таблицы изменилась. Подготовьте новый предпросмотр");
    }

    private List<String> primaryKey() {
        return table.constraints().stream().map(Constraint::kind)
            .filter(ColumnConstraintKind.class::isInstance).map(ColumnConstraintKind.class::cast)
            .filter(ColumnConstraintKind::isPrimaryKey).map(k -> k.detail().columns()).findFirst().orElse(List.of());
    }

    private Column column(String name) {
        return table.columns().stream().filter(c -> sameIdentifier(c.name(), name))
            .findFirst().orElseThrow(SqliteTableRebuild::stale);
    }

    Plan add(Constraint constraint) throws SQLException {
        checks.add(schema.name(), table.name(), constraint);
        boolean alias = constraint.kind() instanceof ColumnConstraintKind key && key.isPrimaryKey()
            && key.detail().columns().size() == 1
            && sameIdentifier(column(key.detail().columns().getFirst()).type().name(), "INTEGER");
        if (alias) warnings.add("Значения INTEGER PRIMARY KEY станут идентификаторами rowid");
        return plan(definition.add(target, constraint), null, integerKey || alias);
    }

    Plan drop(int position) throws SQLException {
        checks.drop(schema.name(), table, position);
        return plan(definition.drop(target, table.constraints().get(position)), null, integerKey);
    }

    Plan alter(String name, Column updated) throws SQLException {
        var old = column(name);
        boolean generated = updated.value() instanceof GeneratedValue;
        if (!updated.nullable() && old.nullable() && !generated) {
            checks.required(schema.name(), table.name(), name);
        }
        if (generated) {
            warnings.add("Значения " + name + " будут вычислены заново. Исходные значения не сохранятся");
        } else if (old.value() instanceof GeneratedValue) {
            warnings.add("Текущие значения " + name + " сохранятся без дальнейшего вычисления");
        }
        if (!sameIdentifier(old.type().name(), updated.type().name())) {
            warnings.add("SQLite преобразует значения " + name + " к типу " + updated.type().name());
            var pk = primaryKey();
            if (!withoutRowId && pk.size() == 1 && sameIdentifier(pk.getFirst(), name)
                && (integerKey || sameIdentifier(updated.type().name(), "INTEGER"))) {
                throw new UnsupportedFeatureException("Сохраните тип первичного ключа " + name + ", связанного с rowid");
            }
        }
        return plan(definition.alter(target, old, updated), updated, integerKey);
    }

    private Plan plan(String create, @Nullable Column updated, boolean alias) throws SQLException {
        var fields = new ArrayList<String>();
        String rowId = null;
        if (!withoutRowId && !alias) {
            rowId = List.of("rowid", "_rowid_", "oid").stream().filter(n -> table.columns().stream()
                .noneMatch(c -> sameIdentifier(c.name(), n))).findFirst()
                .orElseThrow(() -> new UnsupportedFeatureException("Нет доступного имени для переноса rowid"));
            fields.add(quoteIdentifier(rowId));
        }
        for (var column : table.columns()) {
            var next = updated != null && sameIdentifier(updated.name(), column.name()) ? updated : column;
            if (!(next.value() instanceof GeneratedValue)) fields.add(quoteIdentifier(column.name()));
        }
        String list = String.join(", ", fields);
        var commands = new ArrayList<String>();
        // OR ABORT исключает потерю строк из-за ON CONFLICT IGNORE или REPLACE.
        String copy = "INSERT OR ABORT INTO " + target + " (" + list + ") SELECT " + list + " FROM " + source;
        if (SqliteTokenizer.tokens(table.sourceSql()).stream().anyMatch(t -> t.is("AUTOINCREMENT"))) {
            String sequence = qualified(schema.name(), "sqlite_sequence");
            commands.add("UPDATE " + sequence + " SET seq=max(seq,coalesce((SELECT seq FROM " + sequence
                + " WHERE name='" + table.name().replace("'", "''") + "'),0)) WHERE name='" + temporary + "'");
        }
        commands.add("DROP TABLE " + source);
        commands.add("ALTER TABLE " + target + " RENAME TO " + quoteIdentifier(table.name()));
        restoreObjects(commands);
        var affected = new ArrayList<String>();
        for (var child : schema.tables()) {
            if (child == table || child.constraints().stream().anyMatch(c -> c.kind().detail() instanceof ReferenceDetail fk
                && sameIdentifier(fk.reference(), table.name()))) {
                affected.add(child.name());
            }
        }
        String nullable = updated != null && updated.nullable() && !column(updated.name()).nullable() ? updated.name() : null;
        String generated = updated != null && updated.value() instanceof GeneratedValue ? updated.name() : null;
        return new Plan(create, copy, commands, warnings, schema.name(), table.name(), table.sourceSql(), affected,
            copyCheck(updated, rowId), nullable, generated);
    }

    private String copyCheck(@Nullable Column updated, @Nullable String rowId) {
        String count = "SELECT 1 WHERE (SELECT count(*) FROM " + source + ") <> (SELECT count(*) FROM " + target + ")";
        if (updated == null || updated.value() instanceof GeneratedValue
            || sameIdentifier(updated.type().name(), column(updated.name()).type().name())) {
            return count;
        }
        var keys = rowId == null ? primaryKey() : List.of(rowId);
        String join = keys.stream().map(SqliteTableRebuild::keyComparison).collect(Collectors.joining(" AND "));
        String field = quoteIdentifier(updated.name());
        String old = "a." + field;
        String next = "b." + field;
        String invalid = switch (updated.type().name().toUpperCase(Locale.ROOT)) {
            case "INT", "INTEGER" -> "typeof(" + next + ") NOT IN ('integer','null')";
            case "REAL", "NUMERIC" -> "typeof(" + next + ") NOT IN ('integer','real','null')";
            case "TEXT" -> "typeof(" + next + ") NOT IN ('text','null')";
            default -> "0";
        };
        return count + " OR EXISTS (SELECT 1 FROM " + source + " a LEFT JOIN " + target + " b ON " + join
            + " WHERE b." + quoteIdentifier(keys.getFirst()) + " IS NULL OR " + invalid
            + " OR (+" + old + " COLLATE BINARY IS NOT +" + next + " AND CAST(" + old
            + " AS TEXT) COLLATE BINARY IS NOT CAST(" + next + " AS TEXT)))";
    }

    private static String keyComparison(String key) {
        var field = quoteIdentifier(key);
        return "a." + field + "=b." + field;
    }

    // Порядок создания влияет на порядок срабатывания триггеров SQLite.
    private void restoreObjects(List<String> commands) throws SQLException {
        restore(commands, schema.name(), false);
        if (!sameIdentifier(schema.name(), "temp") && table.triggers().stream()
            .anyMatch(t -> sameIdentifier(t.sourceSchema(), "temp"))) {
            restore(commands, "temp", true);
        }
    }

    private void restore(List<String> commands, String namespace, boolean temporaryTrigger) throws SQLException {
        String query = "SELECT type,name,sql FROM " + qualified(namespace, "sqlite_schema")
            + " WHERE tbl_name=? COLLATE NOCASE AND type IN ('index','trigger') AND sql IS NOT NULL"
            + " ORDER BY type,rowid";
        try (var statement = connection.prepareStatement(query)) {
            statement.setString(1, table.name());
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    String name = rows.getString(2);
                    if (temporaryTrigger && table.triggers().stream().noneMatch(t ->
                        sameIdentifier(t.sourceSchema(), "temp") && sameIdentifier(t.name(), name))) continue;
                    String sql = rows.getString(3);
                    var tokens = SqliteTokenizer.tokens(sql);
                    int position = SqliteTokenizer.Token.is(tokens, 1, "UNIQUE") ? 3 : 2;
                    if (!SqliteTokenizer.Token.is(tokens, 0, "CREATE")
                        || !SqliteTokenizer.Token.is(tokens, position - 1, rows.getString(1))) {
                        throw new UnsupportedFeatureException("Не удалось восстановить объект " + name);
                    }
                    int offset = tokens.get(position).start();
                    commands.add(sql.substring(0, offset) + quoteIdentifier(namespace) + "." + sql.substring(offset));
                }
            }
        }
    }
}
