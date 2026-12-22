package org.databasebrowser.sqlite.schema.change;

import static org.databasebrowser.sqlite.schema.change.SqliteConstraintChecks.qualified;
import static org.databasebrowser.sqlite.sql.SqliteIdentifiers.quoteIdentifier;
import static org.databasebrowser.sqlite.sql.SqliteIdentifiers.sameIdentifier;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Schema;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.Trigger;
import org.databasebrowser.core.domain.columns.GeneratedValue;
import org.databasebrowser.core.domain.constraints.ReferenceDetail;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.schema.ObjectKind;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;
import org.databasebrowser.sqlite.jdbc.SqliteErrors;
import org.databasebrowser.sqlite.schema.change.SqliteVerification.Check;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaCatalog;
import org.databasebrowser.sqlite.sql.SqliteIdentifiers;
import org.databasebrowser.sqlite.sql.SqliteTokenizer;
import org.sqlite.SQLiteErrorCode;

final class SqliteDependencyValidator {
    private final Database snapshot;
    private final Connection connection;

    SqliteDependencyValidator(Database snapshot, Connection connection) {
        this.snapshot = snapshot;
        this.connection = connection;
    }

    private Schema schema(String name) {
        return snapshot.schemas().stream().filter(s -> sameIdentifier(s.name(), name))
            .findFirst().orElseThrow(SqliteDependencyValidator::stale);
    }

    private static ConflictException stale() {
        return new ConflictException("Структура базы изменилась. Подготовьте новый предпросмотр");
    }

    private static boolean mentions(String sql, String name) {
        return sql != null && SqliteTokenizer.tokens(sql).stream()
            .anyMatch(t -> sameIdentifier(SqliteIdentifiers.identifier(sql, t), name));
    }

    // В позиции имени таблицы SQLite допускает одинарные кавычки. Ложное совпадение
    // здесь лишь добавит компиляцию запроса, само по себе оно не блокирует DDL.
    private static boolean candidate(String sql, String name) {
        return sql != null && SqliteTokenizer.tokens(sql).stream()
            .anyMatch(t -> sameIdentifier(SqliteIdentifiers.schemaIdentifier(sql, t), name));
    }

    private static boolean columnReference(String sql, String name) {
        if (sql == null) {
            return false;
        }
        var tokens = SqliteTokenizer.tokens(sql);
        for (int i = 0; i < tokens.size(); i++) {
            if (sameIdentifier(SqliteIdentifiers.identifier(sql, tokens.get(i)), name)
                && !SqliteTokenizer.Token.is(tokens, i + 1, "(")
                && !SqliteTokenizer.Token.is(tokens, i - 1, "COLLATE")
                && !SqliteTokenizer.Token.is(tokens, i - 1, "AS")) {
                return true;
            }
        }
        return false;
    }

    private static void dependency(String target, String object) {
        throw new InvalidInputException("Нельзя изменить " + target + ". Сначала измените зависимый объект «" + object + "»");
    }

    private void checkColumn(Table table, String column) {
        String target = table.name() + "." + column;
        for (var index : table.indexes()) {
            if (columnReference(index.terms(), column) || columnReference(index.predicate(), column)) {
                dependency(target, "индекс " + index.name());
            }
        }
        for (var field : table.columns()) {
            if (field.value() instanceof GeneratedValue generated && columnReference(generated.expression(), column)) {
                dependency(target, "вычисляемый столбец " + field.name());
            }
        }
    }

    // Не блокируем изменение из-за уже некорректного запроса. Ошибки ввода-вывода и блокировок не скрываем.
    private boolean track(List<Check> checks, Check check) throws SQLException {
        try {
            check.compile(connection);
            checks.add(check);
            return true;
        } catch (SQLException e) {
            if (SqliteErrors.primaryCode(e) != SQLiteErrorCode.SQLITE_ERROR) {
                throw e;
            }
            return false;
        }
    }

    // При ADD/RENAME возможна неоднозначность SELECT в JOIN. Расширение SELECT * допустимо.
    List<Check> columnViews(String namespace, String table) throws SQLException {
        var checks = new ArrayList<Check>();
        for (var scope : snapshot.schemas()) {
            if (sameIdentifier(scope.name(), namespace) || sameIdentifier(scope.name(), "temp")) {
                for (var view : scope.views()) {
                    if (candidate(view.query(), table)) {
                        track(checks, Check.select(scope.name(), view.name(), "представление " + view.name(), 0));
                    }
                }
            }
        }
        return checks;
    }

    List<Check> drop(String namespace, String name, String column) throws SQLException {
        if (column != null) {
            var table = schema(namespace).tables().stream().filter(t -> sameIdentifier(t.name(), name))
                .findFirst().orElseThrow(SqliteDependencyValidator::stale);
            checkColumn(table, column);
        }
        return dependents(namespace, name, column, column == null);
    }

    List<Check> rebuild(String namespace, String name, String generatedColumn) throws SQLException {
        return dependents(namespace, name, generatedColumn, false);
    }

    private List<Check> dependents(String namespace, String name, String column, boolean removingObject) throws SQLException {
        var checks = new ArrayList<Check>();
        for (var schema : snapshot.schemas()) {
            for (var trigger : schema.unattachedTriggers()) {
                if (candidate(trigger.sourceSql(), name)) {
                    dependency(name, "триггер " + trigger.name() + " с неопределённым владельцем");
                }
            }
            boolean local = sameIdentifier(namespace, schema.name());
            for (var view : schema.views()) {
                if (local && sameIdentifier(view.name(), name)) {
                    continue;
                }
                if ((local || sameIdentifier(schema.name(), "temp")) && candidate(view.query(), name)) {
                    String object = "представление " + view.name();
                    if (removingObject && !mentions(view.query(), "WITH")
                        && references(schema.name(), ObjectKind.VIEW, view.name(), namespace, name)) {
                        dependency(name, object);
                    }
                    var check = Check.select(schema.name(), view.name(), object, view.columns().size());
                    if (track(checks, check) && column != null) {
                        Check.strictView(checks, schema.name(), view, column);
                    }
                }
                triggers(checks, schema.name(), view.name(), view.columns(), view.triggers(), namespace, name, column, removingObject);
            }
            for (var table : schema.tables()) {
                if (table.triggers().isEmpty() || (removingObject && local && sameIdentifier(table.name(), name))) {
                    continue;
                }
                var fields = table.columns().stream().filter(c -> !(c.value() instanceof GeneratedValue))
                    .map(c -> c.name()).toList();
                triggers(checks, schema.name(), table.name(), fields, table.triggers(), namespace, name, column, removingObject);
            }
        }
        return checks;
    }

    private boolean references(String schema, ObjectKind kind, String source, String namespace, String target) {
        var ref = new SchemaObjectRef(schema, kind, source);
        return snapshot.sqlReferences().getOrDefault(ref, List.of()).stream()
            .anyMatch(r -> sameIdentifier(r.schema(), namespace) && sameIdentifier(r.name(), target));
    }

    private void triggers(List<Check> checks, String schema, String owner, List<String> fields, List<Trigger> triggers,
        String namespace, String target, String column, boolean removingObject) throws SQLException {
        for (var trigger : triggers) {
            if (!sameIdentifier(trigger.sourceSchema(), namespace) && !sameIdentifier(trigger.sourceSchema(), "temp")) {
                continue;
            }
            boolean own = sameIdentifier(schema, namespace) && sameIdentifier(owner, target);
            if (!own && !candidate(trigger.sourceSql(), target)) {
                continue;
            }
            String object = "триггер " + trigger.name();
            if (removingObject && references(trigger.sourceSchema(), ObjectKind.TRIGGER, trigger.name(), namespace, target)) {
                dependency(target, object);
            }
            String relation = qualified(schema, owner);
            // Для UPDATE OF компилируем присваивания всем сохраняемым обычным полям.
            String sql = switch (trigger.event().type()) {
                case "INSERT" -> "INSERT INTO " + relation + " DEFAULT VALUES";
                case "DELETE" -> "DELETE FROM " + relation;
                case "UPDATE" -> "UPDATE " + relation + " SET " + fields.stream()
                    .filter(f -> !own || !sameIdentifier(f, column)).map(f -> quoteIdentifier(f) + "=NULL")
                    .collect(Collectors.joining(","));
                default -> throw stale();
            };
            track(checks, new Check(object, "EXPLAIN " + sql, 0));
        }
    }

    List<Check> dropIndex(SqliteSchemaCatalog catalog, String namespace, String name) throws SQLException {
        var schema = schema(namespace);
        for (var owner : schema.tables()) {
            for (var index : owner.indexes()) {
                if (!sameIdentifier(index.name(), name)) {
                    continue;
                }
                if (index.sourceSql() == null) {
                    throw new InvalidInputException("Индекс " + name + " создан для PRIMARY KEY или UNIQUE таблицы "
                        + owner.name() + ". Измените само ограничение");
                }
                var checks = new ArrayList<Check>();
                for (var scope : snapshot.schemas()) {
                    if (sameIdentifier(scope.name(), namespace) || sameIdentifier(scope.name(), "temp")) {
                        for (var view : scope.views()) {
                            if (candidate(view.query(), name) && mentions(view.query(), "INDEXED")) {
                                track(checks, Check.select(scope.name(), view.name(), "представление " + view.name(), 0));
                            }
                        }
                    }
                }
                if (!index.unique() || index.predicate() != null) {
                    return checks;
                }
                var key = catalog.indexKey(schema.name(), index.name());
                if (key.isEmpty()) {
                    return checks;
                }
                for (var child : schema.tables()) {
                    if (child.constraints().stream().anyMatch(c -> c.kind().detail() instanceof ReferenceDetail fk
                        && sameIdentifier(fk.reference(), owner.name()) && fk.referencedColumns().size() == key.size()
                        && key.stream().allMatch(k -> fk.referencedColumns().stream().anyMatch(f -> sameIdentifier(k, f))))) {
                        track(checks, Check.foreignKeys(namespace, child.name()));
                    }
                }
                return checks;
            }
        }
        throw stale();
    }
}
