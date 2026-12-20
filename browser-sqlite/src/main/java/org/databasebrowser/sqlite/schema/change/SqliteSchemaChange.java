package org.databasebrowser.sqlite.schema.change;

import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.databasebrowser.core.domain.Column;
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
import org.databasebrowser.sqlite.schema.change.SqliteChangeValidator.DdlCommand;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaCatalog;
import org.databasebrowser.sqlite.sql.SqliteStatements;

import org.sqlite.SQLiteConnection;
import org.sqlite.SQLiteErrorCode;

public final class SqliteSchemaChange implements SchemaChange {

    private static final String CONFLICT_MESSAGE = "База изменилась. Подготовьте новый предпросмотр";

    private final SQLiteConnection connection;
    private final SqliteSchemaCatalog catalog;
    private final SqliteChangeValidator validator;

    public SqliteSchemaChange(SQLiteConnection connection, SqliteSchemaCatalog catalog) {
        this.connection = connection;
        this.catalog = catalog;

        validator = new SqliteChangeValidator(connection, catalog);
    }

    @Override
    public SchemaChangeDraft prepareCreateTable(String schema, Table table) {
        return single(() -> SqliteDdlRenderer.createTable(schema, table));
    }

    @Override
    public SchemaChangeDraft prepareDropTable(String schema, String table) {
        return single(() -> SqliteDdlRenderer.dropTable(schema, table),
            "Данные удаляемой таблицы будут потеряны");
    }

    @Override
    public SchemaChangeDraft prepareAddColumn(String schema, String table, Column column) {
        return single(() -> SqliteDdlRenderer.addColumn(schema, table, column));
    }

    @Override
    public SchemaChangeDraft prepareRenameColumn(String schema, String table, String oldName, String newName) {
        return single(() -> SqliteDdlRenderer.renameColumn(schema, table, oldName, newName));
    }

    @Override
    public SchemaChangeDraft prepareDropColumn(String schema, String table, String column) {
        return single(() -> SqliteDdlRenderer.dropColumn(schema, table, column),
            "Данные удаляемого столбца будут потеряны");
    }

    @Override
    public SchemaChangeDraft prepareCreateIndex(String schema, String table, Index index) {
        return single(() -> SqliteDdlRenderer.createIndex(schema, table, index));
    }

    @Override
    public SchemaChangeDraft prepareDropIndex(String schema, String index) {
        return single(() -> SqliteDdlRenderer.dropIndex(schema, index));
    }

    @Override
    public SchemaChangeDraft prepareCreateView(String schema, View view) {
        return single(() -> SqliteDdlRenderer.createView(schema, view.name(), view));
    }

    @Override
    public SchemaChangeDraft prepareReplaceView(String schema, View view) {
        return prepare(() -> {
            validator.requireReplaceableView(schema, view);

            // При проверке исходное представление существует, поэтому CREATE проверяем под временным именем.
            String probe = "dbbrowser_probe_" + UUID.randomUUID();

            return List.of(
                new DdlCommand(SqliteDdlRenderer.dropView(schema, view.name())),
                new DdlCommand(
                    SqliteDdlRenderer.createView(schema, view.name(), view),
                    SqliteDdlRenderer.createView(schema, probe, view)
                )
            );
        }, List.of());
    }

    @Override
    public SchemaChangeDraft prepareDropView(String schema, String view) {
        return single(() -> SqliteDdlRenderer.dropView(schema, view));
    }

    @Override
    public void apply(SchemaChangeDraft draft) {
        if (draft.blocked()) {
            throw new InvalidInputException("Нельзя применить план с ошибками");
        }

        var commands = new SqliteStatements(draft.ddl()).script();
        var db = connection.getDatabase();

        try {
            db.exec("BEGIN IMMEDIATE", false);
        } catch (SQLException e) {
            if (e.getErrorCode() == SQLiteErrorCode.SQLITE_BUSY_SNAPSHOT.code) {
                throw new ConflictException(CONFLICT_MESSAGE, e.getErrorCode(), e.getSQLState());
            }

            throw SqliteErrors.sqlFailure(e);
        }

        try {
            if (!Objects.equals(draft.revision(), catalog.databaseVersion()) || !validator.safeConfiguration()) {
                throw new ConflictException(CONFLICT_MESSAGE);
            }

            for (var command : commands) {
                db.exec(command.sql(), false);
            }

            db.exec("COMMIT", false);
        } catch (SQLException | RuntimeException e) {
            try {
                db.exec("ROLLBACK", false);
            } catch (SQLException cleanup) {
                var unknown = new ChangeOutcomeUnknownException("Не удалось подтвердить откат SQLite");
                unknown.addSuppressed(SqliteErrors.sqlFailure(cleanup));

                throw unknown;
            }

            if (e instanceof SQLException error) {
                throw SqliteErrors.sqlFailure(error);
            }

            throw (RuntimeException) e;
        }
    }

    private SchemaChangeDraft single(Supplier<String> generate, String... warnings) {
        return prepare(() -> List.of(new DdlCommand(generate.get())), List.of(warnings));
    }

    private SchemaChangeDraft prepare(Supplier<List<DdlCommand>> generate, List<String> warnings) {
        Object revision = catalog.databaseVersion();
        String ddl = "";

        try {
            if (!validator.safeConfiguration()) {
                return blocked(ddl, revision,
                    "Для изменения схемы включите внешние ключи и выключите writable_schema и legacy_alter_table");
            }

            var commands = generate.get();
            ddl = commands.stream().map(DdlCommand::sql).collect(Collectors.joining(";\n\n"));
            validator.validate(commands);

            return new SchemaChangeDraft(ddl, warnings, List.of(), revision);
        } catch (ConflictException | UnsupportedFeatureException e) {
            throw e;
        } catch (CoreException e) {
            return blocked(ddl, revision, e.getMessage());
        } catch (SQLException e) {
            return blocked(ddl, revision, SqliteErrors.sqlFailure(e).getMessage());
        }
    }

    private static SchemaChangeDraft blocked(String ddl, Object revision, String message) {
        return new SchemaChangeDraft(ddl, List.of(), List.of(message), revision);
    }
}
