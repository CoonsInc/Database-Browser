package org.databasebrowser.sqlite.schema.change;

import static org.databasebrowser.sqlite.sql.SqliteSql.quoteIdentifier;
import static org.databasebrowser.sqlite.sql.SqliteSql.sameIdentifier;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.databasebrowser.core.domain.ChangePlan;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.DataType;
import org.databasebrowser.core.domain.DdlOperation;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.columns.DefaultValue;
import org.databasebrowser.core.domain.columns.GeneratedValue;
import org.databasebrowser.core.domain.constraints.ColumnsDetail;
import org.databasebrowser.core.domain.constraints.ConstraintKind;
import org.databasebrowser.core.domain.constraints.ExpressionDetail;
import org.databasebrowser.core.domain.constraints.ReferenceDetail;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.databasebrowser.core.port.SchemaChange;
import org.databasebrowser.core.port.schema.*;
import org.databasebrowser.sqlite.domain.SqliteConstraintKind;
import org.databasebrowser.sqlite.jdbc.SqliteErrors;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaReader;
import org.databasebrowser.sqlite.sql.SqliteSql;
import org.sqlite.SQLiteConnection;
import org.sqlite.SQLiteErrorCode;

public final class SqliteSchemaChange implements SchemaChange {
    private static final List<DataType> TYPES = Stream.of("INTEGER", "INT", "REAL", "TEXT", "BLOB", "NUMERIC", "ANY")
        .<DataType>map(name -> () -> name).toList();

    private final SQLiteConnection connection;
    private final SqliteSchemaReader reader;

    public SqliteSchemaChange(SQLiteConnection connection, SqliteSchemaReader reader) {
        this.connection = connection;
        this.reader = reader;
    }

    @Override
    public List<DataType> availableTypes() {
        return TYPES;
    }

    @Override
    public List<ConstraintKind> availableConstraintKinds() {
        return List.of(SqliteConstraintKind.values());
    }

    @Override
    public PreparedChange prepare(SchemaEdit edit) {
        List<String> sql = List.of();
        try {
            if (!safeConfiguration()) {
                return blocked(sql, "Для изменения схемы включите внешние ключи и выключите writable_schema и legacy_alter_table");
            }

            Object revision = reader.revision();
            sql = statements(edit);
            validate(edit, sql);
            if (!revision.equals(reader.revision())) {
                throw conflict();
            }

            var warnings = switch (edit.kind()) {
                case DROP_TABLE, DROP_COLUMN -> List.of("Данные удаляемого объекта будут потеряны");
                default -> List.<String>of();
            };
            var plan = new ChangePlan(sql.stream().map(text -> new DdlOperation(text, warnings, List.of())).toList());
            return new PreparedChange(plan, () -> apply(plan, revision));
        } catch (CoreException e) {
            if (e.code() == ErrorCode.CONFLICT || e.code() == ErrorCode.UNSUPPORTED) {
                throw e;
            }
            return blocked(sql, e.getMessage());
        } catch (SQLException e) {
            return blocked(sql, SqliteErrors.failure(e, ErrorCode.SQL).getMessage());
        }
    }

    private void validate(SchemaEdit edit, List<String> sql) throws SQLException {
        for (String statement : sql) {
            SqliteSql.validateSingleStatement(statement);
        }

        for (int i = 0; i < sql.size(); i++) {
            String statement = edit.kind() == ChangeKind.ALTER_VIEW && i == 1
                ? createView(edit.target().schema(), "dbbrowser_probe_" + UUID.randomUUID(), ((ViewEdit) edit).view())
                : sql.get(i);
            try (var prepared = connection.prepareStatement("EXPLAIN " + statement)) {
                // Проверяем компиляцию будущей команды без изменения схемы.
            }
        }
    }

    private void apply(ChangePlan plan, Object revision) {
        var db = connection.getDatabase();
        try {
            db.exec("BEGIN IMMEDIATE", false);
        } catch (SQLException e) {
            if (e.getErrorCode() == SQLiteErrorCode.SQLITE_BUSY_SNAPSHOT.code) {
                throw conflict();
            }
            throw SqliteErrors.failure(e, ErrorCode.SQL);
        }

        try {
            if (!revision.equals(reader.revision()) || !safeConfiguration()) {
                throw conflict();
            }
            for (var operation : plan.operations()) {
                db.exec(operation.sql(), false);
            }
            db.exec("COMMIT", false);
        } catch (SQLException | RuntimeException e) {
            try {
                db.exec("ROLLBACK", false);
            } catch (SQLException cleanup) {
                var unknown = new CoreException(ErrorCode.OUTCOME_UNKNOWN, "Не удалось подтвердить откат SQLite");
                unknown.addSuppressed(SqliteErrors.failure(cleanup, ErrorCode.SQL));
                throw unknown;
            }
            if (e instanceof SQLException error) {
                throw SqliteErrors.failure(error, ErrorCode.SQL);
            }
            throw (RuntimeException) e;
        }
    }

    private List<String> statements(SchemaEdit edit) {
        var ref = edit.target();
        String target = qualified(ref.schema(), ref.name());
        return switch (edit.kind()) {
            case CREATE_TABLE -> {
                var table = ((TableEdit) edit).table();
                requireName(ref.name(), table.name());
                yield List.of(createTable(target, table));
            }
            case DROP_TABLE -> List.of("DROP TABLE " + target);
            case ADD_COLUMN, DROP_COLUMN, ALTER_COLUMN -> List.of(columnChange(target, (ColumnEdit) edit));
            case CREATE_INDEX -> List.of(createIndex(target, (IndexEdit) edit));
            case DROP_INDEX -> List.of("DROP INDEX " + target);
            case CREATE_VIEW -> {
                var view = ((ViewEdit) edit).view();
                requireName(ref.name(), view.name());
                yield List.of(createView(ref.schema(), ref.name(), view));
            }
            case DROP_VIEW -> List.of("DROP VIEW " + target);
            case ALTER_VIEW -> replaceView(target, (ViewEdit) edit);
            case ADD_CONSTRAINT, DROP_CONSTRAINT -> throw unsupported();
        };
    }

    private String columnChange(String target, ColumnEdit edit) {
        return "ALTER TABLE " + target + switch (edit.kind()) {
            case ADD_COLUMN -> " ADD COLUMN " + column(edit.column());
            case DROP_COLUMN -> " DROP COLUMN " + identifier(edit.existingName());
            case ALTER_COLUMN -> {
                var old = reader.read().schemas().stream().filter(schema -> sameIdentifier(schema.name(), edit.target().schema()))
                    .flatMap(schema -> schema.tables().stream())
                    .filter(table -> sameIdentifier(table.name(), edit.target().name()))
                    .flatMap(table -> table.columns().stream()).filter(column -> sameIdentifier(column.name(), edit.existingName()))
                    .findFirst().orElseThrow(SqliteSchemaChange::conflict);
                var desired = edit.column();
                if (old.name().equals(desired.name())
                    || !sameIdentifier(old.type().name(), desired.type().name())
                    || old.nullable() != desired.nullable() || !sameColumnValue(old, desired)) {
                    throw unsupported();
                }
                yield " RENAME COLUMN " + identifier(old.name()) + " TO " + identifier(desired.name());
            }
            default -> throw new IllegalStateException();
        };
    }

    private static boolean sameColumnValue(Column old, Column desired) {
        if (old.value() instanceof GeneratedValue from && desired.value() instanceof GeneratedValue to) {
            return from.expression().equals(to.expression()) && sameIdentifier(from.mode().type(), to.mode().type());
        }
        return Objects.equals(old.value(), desired.value());
    }

    private List<String> replaceView(String target, ViewEdit edit) {
        var ref = edit.target();
        var replacement = edit.view();
        var original = reader.read().schemas().stream().filter(schema -> sameIdentifier(schema.name(), ref.schema()))
            .flatMap(schema -> schema.views().stream()).filter(view -> sameIdentifier(view.name(), ref.name()))
            .findFirst().orElseThrow(SqliteSchemaChange::conflict);
        if (!sameIdentifier(original.name(), replacement.name()) || !original.triggers().isEmpty()
            || !replacement.triggers().isEmpty()) {
            throw new CoreException(ErrorCode.UNSUPPORTED, "Замена требует одноимённого представления без триггеров");
        }
        return List.of("DROP VIEW " + target, createView(ref.schema(), original.name(), replacement));
    }

    private static String createIndex(String target, IndexEdit edit) {
        var index = edit.index();
        requireName(edit.target().name(), index.name());
        String prefix = index.unique() ? "CREATE UNIQUE INDEX " : "CREATE INDEX ";
        return prefix + target + " ON " + identifier(edit.tableName()) + " (" + index.terms() + ")"
            + (index.predicate() == null ? "" : " WHERE " + index.predicate());
    }

    private static String createView(String schema, String name, View view) {
        if (!view.triggers().isEmpty()) {
            throw unsupported();
        }
        String columns = view.columns().isEmpty() ? "" : " (" + names(view.columns()) + ")";
        SqliteSql.estimatedPlanSql(view.query());
        var first = SqliteSql.tokens(view.query()).get(0);
        if (!first.is("SELECT") && !first.is("WITH") && !first.is("VALUES")) {
            throw new CoreException(ErrorCode.INVALID_INPUT, "Укажите запрос для представления");
        }
        return "CREATE VIEW " + qualified(schema, name) + columns + " AS " + view.query();
    }

    private static String createTable(String target, Table table) {
        if (!table.indexes().isEmpty() || !table.triggers().isEmpty()) {
            throw new CoreException(ErrorCode.UNSUPPORTED, "Создайте индексы и триггеры отдельно");
        }
        List<String> definitions = new ArrayList<>();
        table.columns().forEach(column -> definitions.add(column(column)));
        table.constraints().forEach(constraint -> definitions.add(constraint(constraint)));
        return "CREATE TABLE " + target + " (\n    " + String.join(",\n    ", definitions) + "\n)";
    }

    private static String column(Column column) {
        String type = column.type().name();
        String declared = type.isEmpty() ? "" : " " + (TYPES.stream().anyMatch(value -> value.name().equals(type))
            ? type : identifier(type));
        return identifier(column.name()) + declared + (column.nullable() ? "" : " NOT NULL") + columnValue(column);
    }

    private static String columnValue(Column column) {
        if (column.value() instanceof DefaultValue fallback) {
            return " DEFAULT (" + fallback.expression() + ")";
        }
        if (column.value() instanceof GeneratedValue generated) {
            String mode = generated.mode().type();
            if (!sameIdentifier(mode, "VIRTUAL") && !sameIdentifier(mode, "STORED")) {
                throw unsupported();
            }
            return " GENERATED ALWAYS AS (" + generated.expression() + ") " + mode;
        }
        return "";
    }

    private static String constraint(Constraint constraint) {
        String name = constraint.name() == null ? "" : "CONSTRAINT " + identifier(constraint.name()) + " ";
        if (!(constraint.kind() instanceof SqliteConstraintKind kind)) {
            throw unsupported();
        }
        return name + switch (kind) {
            case PRIMARY_KEY, UNIQUE -> {
                if (!(constraint.detail() instanceof ColumnsDetail columns)) {
                    throw unsupported();
                }
                yield (kind == SqliteConstraintKind.PRIMARY_KEY ? "PRIMARY KEY" : "UNIQUE")
                    + " (" + names(columns.columns()) + ")";
            }
            case CHECK -> {
                if (!(constraint.detail() instanceof ExpressionDetail expression)) {
                    throw unsupported();
                }
                yield "CHECK (" + expression.expression() + ")";
            }
            case FOREIGN_KEY -> {
                if (!(constraint.detail() instanceof ReferenceDetail reference)) {
                    throw unsupported();
                }
                yield "FOREIGN KEY (" + names(reference.columns()) + ") REFERENCES " + identifier(reference.reference())
                    + (reference.referencedColumns().isEmpty() ? "" : " (" + names(reference.referencedColumns()) + ")");
            }
        };
    }

    private boolean safeConfiguration() throws SQLException {
        return reader.pragma("foreign_keys") == 1 && reader.pragma("writable_schema") == 0
            && reader.pragma("legacy_alter_table") == 0;
    }

    private static String qualified(String schema, String name) {
        return identifier(schema) + "." + identifier(name);
    }

    private static String names(List<String> names) {
        return names.stream().map(SqliteSchemaChange::identifier).collect(Collectors.joining(", "));
    }

    private static void requireName(String expected, String actual) {
        if (!sameIdentifier(expected, actual)) {
            throw new CoreException(ErrorCode.INVALID_INPUT, "Имя объекта не совпадает с формой");
        }
    }

    private static String identifier(String name) {
        if (name == null || name.isBlank() || name.indexOf(0) >= 0) {
            throw new CoreException(ErrorCode.INVALID_INPUT, "Укажите имя объекта схемы");
        }
        return quoteIdentifier(name);
    }

    private static PreparedChange blocked(List<String> sql, String message) {
        var text = sql.isEmpty() ? "" : String.join(";\n", sql);
        return new PreparedChange(new ChangePlan(List.of(new DdlOperation(text, List.of(), List.of(message)))), null);
    }

    private static CoreException unsupported() {
        return new CoreException(ErrorCode.UNSUPPORTED, "Изменение требует перестройки таблицы или не поддерживается SQLite");
    }

    private static CoreException conflict() {
        return new CoreException(ErrorCode.CONFLICT, "База изменилась. Подготовьте новый предпросмотр");
    }
}
