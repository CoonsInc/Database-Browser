package org.databasebrowser.sqlite.schema.change;

import static org.databasebrowser.sqlite.schema.change.SqliteConstraintChecks.qualified;
import static org.databasebrowser.sqlite.sql.SqliteIdentifiers.sameIdentifier;
import static org.databasebrowser.sqlite.sql.SqliteIdentifiers.strictIdentifiers;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Index;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.columns.GeneratedValue;
import org.databasebrowser.core.domain.constraints.ExpressionDetail;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.sqlite.jdbc.SqliteErrors;
import org.databasebrowser.sqlite.schema.change.SqliteVerification.Check;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaCatalog;
import org.sqlite.SQLiteConnection;

final class SqliteChangeValidator {
    private final SQLiteConnection connection;
    private final SqliteSchemaCatalog catalog;
    private final SqliteConstraintChecks data;
    private final Supplier<Database> snapshot;

    SqliteChangeValidator(SQLiteConnection connection, SqliteSchemaCatalog catalog, Supplier<Database> snapshot) {
        this.snapshot = snapshot;
        this.connection = connection;
        this.catalog = catalog;
        data = new SqliteConstraintChecks(connection);
    }

    SqliteDependencyValidator dependencies() {
        return new SqliteDependencyValidator(snapshot.get(), connection);
    }

    boolean safeConfiguration() throws SQLException {
        return catalog.pragma("foreign_keys") == 1 && catalog.pragma("writable_schema") == 0
            && catalog.pragma("legacy_alter_table") == 0;
    }

    void requireReplaceableView(String schema, View view) {
        if (catalog.hasViewTriggers(schema, view.name()) || !view.triggers().isEmpty()) {
            throw new UnsupportedFeatureException("У представления " + view.name()
                + " есть триггеры. Перед заменой сохраните и перенесите их определения");
        }
    }

    void compile(String sql) throws SQLException {
        try (var prepared = connection.prepareStatement("EXPLAIN " + strictIdentifiers(sql, null))) {
            // Компиляция на исходном подключении учитывает его настройки и доступные функции.
        }
    }

    private static void available(String name) {
        if (name.length() >= 7 && sameIdentifier(name.substring(0, 7), "sqlite_")) {
            throw new InvalidInputException("Имя " + name + " зарезервировано. Выберите имя без префикса sqlite_");
        }
    }

    List<Check> createTable(String schema, Table table) throws SQLException {
        available(table.name());
        for (var constraint : table.constraints()) {
            if (constraint.kind().detail() instanceof ExpressionDetail check) {
                SqliteConstraintChecks.expressions(check.expression(), false);
            }
        }
        if (table.columns().stream().anyMatch(c -> c.value() instanceof GeneratedValue)) {
            return List.of(Check.insert(schema, table.name(), "таблицу " + table.name()));
        }
        return List.of();
    }

    List<Check> addColumn(String schema, String table, Column column) throws SQLException {
        String target = qualified(schema, table);
        String field = table + "." + column.name();
        if (column.value() instanceof GeneratedValue generated) {
            if (sameIdentifier(generated.mode().type(), "STORED")) {
                throw new InvalidInputException("Для добавления " + field + " выберите VIRTUAL вместо STORED");
            }
            if (!column.nullable() && data.exists("SELECT 1 FROM " + target + " WHERE ("
                + generated.expression() + "\n) IS NULL")) {
                throw new InvalidInputException("Вычисление " + field + " даёт NULL. Измените выражение или снимите NOT NULL");
            }
        } else if (column.value() == null && !column.nullable() && data.exists("SELECT 1 FROM " + target)) {
            throw new InvalidInputException("В таблице " + table + " есть строки. Для NOT NULL "
                + field + " укажите непустое значение DEFAULT, отличное от NULL");
        }
        var checks = dependencies().columnViews(schema, table);
        if (column.value() instanceof GeneratedValue) {
            checks.addFirst(Check.select(schema, table, "столбец " + field, 0));
        }
        return checks;
    }

    List<Check> createIndex(String schema, String table, Index index) throws SQLException {
        available(index.name());
        data.index(schema, table, index);
        return List.of();
    }

    List<Check> view(String schema, View view, boolean replace) throws SQLException {
        available(view.name());
        // Вне VIEW имена могут разрешаться в temp или в другой подключённой базе.
        String object = "представление " + view.name();
        var checks = new ArrayList<Check>();
        checks.add(Check.select(schema, view.name(), object, view.columns().size()));
        if (!replace && sameIdentifier(schema, "main") && snapshot.get().schemas().stream().allMatch(s ->
            sameIdentifier(s.name(), "main") || (s.tables().isEmpty() && s.views().isEmpty()))) {
            new Check(object, strictIdentifiers(view.query(), null), view.columns().size()).compile(connection);
        } else {
            Check.strictView(checks, schema, view, null);
        }
        if (replace) checks.addAll(dependencies().drop(schema, view.name(), null));
        return checks;
    }

    private static String missingName(String detail) {
        var name = Pattern.compile("no such (?:column|table): ([\\p{L}_][\\p{L}0-9_$.]{0,100})[)]?$")
            .matcher(detail);
        return name.find() ? " (" + name.group(1) + ")" : "";
    }

    static String diagnostic(String target, SQLException error) {
        var failure = SqliteErrors.sqlFailure(error);
        String detail = String.valueOf(error.getMessage());
        String reason = failure.getMessage();
        if (detail.contains("reserved for internal use")) {
            reason = "имя зарезервировано, уберите префикс sqlite_";
        } else if (detail.contains("loop") || detail.contains("circular")) {
            reason = "циклическая ссылка, разорвите цикл в выражениях";
        } else if (detail.contains("foreign key mismatch")) {
            reason = "внешний ключ потеряет родительский ключ. Сохраните равноценный уникальный индекс";
        } else if (detail.contains("unknown datatype") || detail.contains("missing datatype")) {
            reason = "для STRICT укажите тип INTEGER, INT, REAL, TEXT, BLOB или ANY";
        } else if (detail.contains("ambiguous")) {
            reason = "неоднозначная ссылка, уточните имена столбцов в представлениях и триггерах";
        } else if (detail.contains("no such index")) {
            reason = "запрос требует удаляемый индекс. Измените INDEXED BY";
        } else if (detail.contains("no such column") || detail.contains("no such table")) {
            reason = "таблица или столбец не найдены" + missingName(detail)
                + ". Проверьте ссылки в выражениях, CHECK и зависимых объектах";
        } else if (detail.contains("no such function")) {
            reason = "функция не найдена. Выберите доступную функцию SQLite";
        } else if (detail.contains("no such collation")) {
            reason = "неизвестное правило сортировки. Проверьте COLLATE";
        } else if (detail.contains("may not be used") || detail.contains("misuse of")) {
            reason = "выражение недопустимо в этом месте. Проверьте функции, параметры и подзапросы";
        } else if (detail.contains("values for") || detail.contains("columns but") || detail.contains("columns for")) {
            reason = "число имён результата должно совпадать с числом столбцов запроса";
        } else if (detail.contains("default") || detail.contains("DEFAULT")) {
            reason = "проверьте DEFAULT, для существующих строк нужна константа, а для NOT NULL исключите NULL";
        } else if (detail.contains("UNIQUE constraint failed")) {
            reason = "после переноса появились повторяющиеся значения ключа или уникального индекса";
        } else if (detail.contains("NOT NULL constraint failed")) {
            reason = "после переноса обязательный столбец содержит NULL";
        } else if (detail.contains("CHECK constraint failed")) {
            reason = "переносимые строки нарушают CHECK";
        } else if (detail.contains("generated column") && (detail.contains("UPDATE") || detail.contains("INSERT"))) {
            reason = "нельзя записывать значения в вычисляемый столбец. Проверьте связанные триггеры";
        } else if (detail.contains("cannot store") || detail.contains("datatype mismatch")) {
            reason = "существующие значения несовместимы с новым типом столбца";
        } else if (detail.contains("UNIQUE") || detail.contains("PRIMARY KEY")) {
            reason = "измените ограничение PRIMARY KEY или UNIQUE отдельно от столбца или внутреннего индекса";
        } else if (detail.contains("virtual table")) {
            reason = "проверьте допустимость операции для виртуальной таблицы";
        } else if (detail.contains("syntax error") || detail.contains("incomplete input")) {
            reason = "ошибка синтаксиса, проверьте выражения и скобки";
        } else if (detail.contains("prohibited") || detail.contains("non-deterministic")) {
            reason = "уберите подзапросы, параметры и недопустимые функции из выражения";
        }
        var related = Pattern.compile("error in (?:view|trigger|index) ([\\p{L}_][\\p{L}0-9_$. ]{0,100}?)(?: after |:)")
            .matcher(detail);
        if (related.find()) {
            reason += ". Проверьте зависимый объект «" + related.group(1) + "»";
        }
        return "Не удалось изменить " + target + ". Причина (SQLite " + failure.vendorCode() + ") — " + reason;
    }
}
