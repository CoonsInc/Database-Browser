package org.databasebrowser.sqlite.schema.change;

import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Index;
import org.databasebrowser.core.domain.SchemaChangeDraft;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.error.ChangeOutcomeUnknownException;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.core.port.SchemaChange;
import org.databasebrowser.sqlite.jdbc.SqliteErrors;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaCatalog;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaReader;
import org.databasebrowser.sqlite.sql.SqliteStatements;

import org.sqlite.SQLiteConnection;
import org.sqlite.SQLiteErrorCode;

public final class SqliteSchemaChange implements SchemaChange {

    private static final String CONFLICT_MESSAGE = "База изменилась. Подготовьте новый предпросмотр";

    private final SQLiteConnection connection;
    private final SqliteSchemaCatalog catalog;
    private final SqliteChangeValidator validator;
    private final Supplier<Database> snapshot;

    public SqliteSchemaChange(SQLiteConnection connection, SqliteSchemaCatalog catalog) {
        this(connection, catalog, () -> new SqliteSchemaReader(connection, catalog).read());
    }

    private SqliteSchemaChange(SQLiteConnection connection, SqliteSchemaCatalog catalog, Supplier<Database> snapshot) {
        this.connection = connection;
        this.catalog = catalog;
        this.snapshot = snapshot;
        validator = new SqliteChangeValidator(connection, catalog, snapshot);
    }

    @Override
    public SchemaChange forSnapshot(Database snapshot) {
        return new SqliteSchemaChange(connection, catalog, () -> snapshot);
    }

    @Override
    public SchemaChangeDraft prepareCreateTable(String schema, Table table) {
        return single(() -> SqliteDdlRenderer.createTable(schema, table), "таблицу " + table.name(),
            () -> validator.createTable(schema, table));
    }

    @Override
    public SchemaChangeDraft prepareDropTable(String schema, String table) {
        return single(() -> SqliteDdlRenderer.dropTable(schema, table),
            "таблицу " + table, () -> validator.dependencies().drop(schema, table, null),
            "Таблица " + table + " будет удалена вместе с данными, собственными индексами и триггерами");
    }

    @Override
    public SchemaChangeDraft prepareAddColumn(String schema, String table, Column column) {
        return single(() -> SqliteDdlRenderer.addColumn(schema, table, column),
            "столбец " + table + "." + column.name(), () -> validator.addColumn(schema, table, column));
    }

    @Override
    public SchemaChangeDraft prepareAlterColumn(String schema, String table, String columnName, Column updated) {
        return rebuild(schema, table, change -> change.alter(columnName, updated));
    }

    @Override
    public SchemaChangeDraft prepareAddConstraint(String schema, String table, Constraint constraint) {
        return rebuild(schema, table, change -> change.add(constraint));
    }

    @Override
    public SchemaChangeDraft prepareDropConstraint(String schema, Table table, int constraintIndex) {
        return rebuild(schema, table.name(), change -> change.drop(constraintIndex));
    }

    @FunctionalInterface
    private interface RebuildOperation {
        SqliteTableRebuild.Plan plan(SqliteTableRebuild change) throws SQLException;
    }

    private SchemaChangeDraft rebuild(String schema, String table, RebuildOperation operation) {
        Object revision = catalog.databaseVersion();
        String ddl = "";
        String target = "таблицу " + table;
        try {
            if (!validator.safeConfiguration() || catalog.pragma("ignore_check_constraints") != 0) {
                return blocked(ddl, revision, "Включите проверку FK и CHECK, выключите writable_schema и legacy_alter_table");
            }
            var database = snapshot.get();
            var plan = operation.plan(new SqliteTableRebuild(connection, database, schema, table));
            var commands = plan.commands();
            ddl = String.join(";\n\n", commands);
            for (var command : commands) {
                new SqliteStatements(command).validateSingleStatement();
            }
            validator.compile(plan.create());
            var checks = new SqliteDependencyValidator(database, connection).rebuild(schema, table, plan.generatedColumn());
            checks.add(SqliteVerification.Check.select(schema, table, target, 0));
            var verification = new SqliteVerification(revision, ddl, target, checks, plan);
            return new SchemaChangeDraft(ddl, plan.warnings(), List.of(), revision, verification);
        } catch (InvalidInputException e) {
            return blocked(ddl, revision, e.getMessage());
        } catch (SQLException e) {
            return blocked(ddl, revision, target, e);
        }
    }

    @Override
    public SchemaChangeDraft prepareRenameColumn(String schema, String table, String oldName, String newName) {
        return single(() -> SqliteDdlRenderer.renameColumn(schema, table, oldName, newName),
            "имя " + table + "." + oldName + " на " + newName,
            () -> validator.dependencies().columnViews(schema, table));
    }

    @Override
    public SchemaChangeDraft prepareDropColumn(String schema, String table, String column) {
        return single(() -> SqliteDdlRenderer.dropColumn(schema, table, column),
            "столбец " + table + "." + column, () -> validator.dependencies().drop(schema, table, column),
            "Данные удаляемого столбца будут потеряны");
    }

    @Override
    public SchemaChangeDraft prepareCreateIndex(String schema, String table, Index index) {
        return single(() -> SqliteDdlRenderer.createIndex(schema, table, index),
            "индекс " + index.name() + " таблицы " + table, () -> validator.createIndex(schema, table, index));
    }

    @Override
    public SchemaChangeDraft prepareDropIndex(String schema, String index) {
        return single(() -> SqliteDdlRenderer.dropIndex(schema, index),
            "индекс " + index, () -> validator.dependencies().dropIndex(catalog, schema, index),
            "После удаления индекса " + index + " поиск может замедлиться. Если индекс уникальный, он перестанет проверять повторы");
    }

    @Override
    public SchemaChangeDraft prepareCreateView(String schema, View view) {
        return single(() -> SqliteDdlRenderer.createView(schema, view.name(), view),
            "представление " + view.name(), () -> validator.view(schema, view, false));
    }

    @Override
    public SchemaChangeDraft prepareReplaceView(String schema, View view) {
        return prepare(() -> {
            validator.requireReplaceableView(schema, view);
            return List.of(SqliteDdlRenderer.dropView(schema, view.name()),
                SqliteDdlRenderer.createView(schema, view.name(), view));
        }, "представление " + view.name(),
            () -> validator.view(schema, view, true), List.of());
    }

    @Override
    public SchemaChangeDraft prepareDropView(String schema, String view) {
        return single(() -> SqliteDdlRenderer.dropView(schema, view),
            "представление " + view, () -> validator.dependencies().drop(schema, view, null),
            "Представление " + view + " и его собственные триггеры будут удалены. Данные таблиц сохранятся");
    }

    @Override
    public void apply(SchemaChangeDraft draft) {
        if (draft.blocked()) {
            throw new InvalidInputException("Нельзя применить план с ошибками");
        }

        if (!(draft.verification() instanceof SqliteVerification verification) || !verification.ddl().equals(draft.ddl())) {
            throw new InvalidInputException("Для этого DDL необходим новый предпросмотр SQLite");
        }
        if (!verification.revision().equals(draft.revision())) {
            throw new ConflictException(CONFLICT_MESSAGE);
        }
        if (verification.rebuild() == null) {
            transaction(draft, verification, new SqliteStatements(draft.ddl()).script());
            return;
        }
        try {
            if (!validator.safeConfiguration() || catalog.pragma("ignore_check_constraints") != 0) {
                throw new ConflictException(CONFLICT_MESSAGE);
            }
            // DROP старой таблицы не должен запускать ON DELETE. SQLite меняет foreign_keys только вне транзакции.
            try {
                connection.getDatabase().exec("PRAGMA foreign_keys=OFF", false);
                connection.getDatabase().exec("PRAGMA legacy_alter_table=ON", false);
                transaction(draft, verification, List.of());
            } finally {
                restoreConfiguration();
            }
        } catch (SQLException e) {
            throw SqliteErrors.sqlFailure(e);
        }
    }

    private void restoreConfiguration() {
        try {
            connection.getDatabase().exec("PRAGMA foreign_keys=ON", false);
            connection.getDatabase().exec("PRAGMA legacy_alter_table=OFF", false);
            if (validator.safeConfiguration()) return;
        } catch (SQLException e) {
            var failure = new ChangeOutcomeUnknownException("Не удалось восстановить настройки SQLite. Переподключитесь к базе");
            failure.initCause(e);
            throw failure;
        }
        throw new ChangeOutcomeUnknownException("Проверьте настройки SQLite и переподключитесь к базе");
    }

    private void transaction(SchemaChangeDraft draft, SqliteVerification verification, List<SqliteStatements.Command> commands) {
        var db = connection.getDatabase();

        try {
            db.exec("BEGIN IMMEDIATE", false);
        } catch (SQLException e) {
            if (e.getErrorCode() == SQLiteErrorCode.SQLITE_BUSY_SNAPSHOT.code) {
                throw new ConflictException(CONFLICT_MESSAGE, e.getErrorCode(), e.getSQLState()).withCause(e);
            }

            throw SqliteErrors.sqlFailure(e);
        }

        try {
            var rebuild = verification.rebuild();
            boolean configured = rebuild == null ? validator.safeConfiguration()
                : catalog.pragma("foreign_keys") == 0 && catalog.pragma("legacy_alter_table") == 1
                    && catalog.pragma("writable_schema") == 0 && catalog.pragma("ignore_check_constraints") == 0;
            if (!Objects.equals(draft.revision(), catalog.databaseVersion()) || !configured) {
                throw new ConflictException(CONFLICT_MESSAGE);
            }

            if (rebuild != null) {
                rebuild.execute(connection);
            } else {
                for (var command : commands) {
                    db.exec(command.sql(), false);
                }
            }
            verification.verify(connection);
            db.exec("COMMIT", false);
        } catch (SQLException | RuntimeException e) {
            try {
                db.exec("ROLLBACK", false);
            } catch (SQLException cleanup) {
                var unknown = new ChangeOutcomeUnknownException("Не удалось подтвердить откат SQLite");
                unknown.initCause(e);
                unknown.addSuppressed(SqliteErrors.sqlFailure(cleanup));

                throw unknown;
            }

            if (e instanceof SQLException error) {
                throw SqliteVerification.failure(verification.target(), error);
            }

            throw (RuntimeException) e;
        }
    }

    @FunctionalInterface
    private interface PreviewCheck {
        List<SqliteVerification.Check> validate() throws SQLException;
    }

    private SchemaChangeDraft single(Supplier<String> generate, String target, PreviewCheck check, String... warnings) {
        return prepare(() -> List.of(generate.get()), target, check, List.of(warnings));
    }

    private SchemaChangeDraft prepare(Supplier<List<String>> generate, String target, PreviewCheck check, List<String> warnings) {
        Object revision = catalog.databaseVersion();
        String ddl = "";

        try {
            if (!validator.safeConfiguration()) {
                return blocked(ddl, revision,
                    "Для изменения схемы включите внешние ключи и выключите writable_schema и legacy_alter_table");
            }

            var commands = generate.get();
            ddl = String.join(";\n\n", commands);
            for (String command : commands) {
                new SqliteStatements(command).validateSingleStatement();
            }
            // При замене CREATE VIEW можно скомпилировать только после DROP внутри транзакции.
            if (commands.size() == 1) {
                validator.compile(commands.getFirst());
            }
            var verification = new SqliteVerification(revision, ddl, target, check.validate(), null);

            return new SchemaChangeDraft(ddl, warnings, List.of(), revision, verification);
        } catch (ConflictException | UnsupportedFeatureException e) {
            throw e;
        } catch (CoreException e) {
            if (e.vendorCode() != null) {
                throw e;
            }
            String message = e.getMessage();
            if (message.startsWith("SQLite ") || message.startsWith("SQL ")) {
                message = "Проверьте " + target + ". Укажите одну команду и закройте кавычки";
            }
            return new SchemaChangeDraft(ddl, List.of(), List.of(message), revision, null, e);
        } catch (SQLException e) {
            return blocked(ddl, revision, target, e);
        }
    }

    private static SchemaChangeDraft blocked(String ddl, Object revision, String target, SQLException cause) {
        var failure = SqliteVerification.failure(target, cause);
        return new SchemaChangeDraft(ddl, List.of(), List.of(failure.getMessage()), revision, null, failure);
    }

    private static SchemaChangeDraft blocked(String ddl, Object revision, String message) {
        return new SchemaChangeDraft(ddl, List.of(), List.of(message), revision);
    }
}
