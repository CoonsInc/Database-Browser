package org.databasebrowser.sqlite.jdbc;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.OptionalLong;
import java.util.function.LongSupplier;

import org.databasebrowser.core.domain.error.ChangeOutcomeUnknownException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.databasebrowser.core.port.SqlExecutor;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaCatalog;
import org.databasebrowser.sqlite.sql.SqliteStatements;
import org.databasebrowser.sqlite.sql.SqliteStatements.Command;

import org.jspecify.annotations.Nullable;
import org.sqlite.SQLiteConnection;

public final class SqliteQueryExecutor implements SqlExecutor, AutoCloseable {

    private final SQLiteConnection connection;
    private final SqliteSchemaCatalog catalog;
    private final SqliteScalarReader reader = new SqliteScalarReader();

    public SqliteQueryExecutor(SQLiteConnection connection) {
        this(connection, new SqliteSchemaCatalog(connection));
    }

    public SqliteQueryExecutor(SQLiteConnection connection, SqliteSchemaCatalog catalog) {
        this.catalog = catalog;
        this.connection = connection;
    }

    @Override
    public String singleSelect(String sql) {
        return new SqliteStatements(sql).singleSelect();
    }

    @Override
    public LongSupplier prepareReadOnlyScalar(String sql, Duration timeout) {
        synchronized (connection) {
            try {
                return reader.prepare(connection, catalog.databases(), singleSelect(sql), timeout);
            } catch (SQLException e) {
                throw SqliteErrors.sqlFailure(e);
            }
        }
    }

    @Override
    public void close() throws SQLException {
        reader.close();
    }

    @Override
    public SqlCursor query(String sql, Duration timeout, @Nullable Object... parameters) {
        synchronized (connection) {
            var statements = new SqliteStatements(sql);

            if (!statements.isScript()) {
                return executeSingle(statements, timeout, parameters);
            }

            if (parameters.length != 0) {
                throw new UnsupportedFeatureException("Параметры поддерживаются для одной команды SQL");
            }

            return executeScript(statements.script(), timeout);
        }
    }

    private SqlCursor executeSingle(SqliteStatements statements, Duration timeout, @Nullable Object[] parameters) {
        var command = statements.single();
        var progress = new SqliteProgress(connection, timeout, !statements.isBusyTimeoutPragma());
        PreparedStatement statement = null;

        try (progress) {
            statement = connection.prepareStatement(command.sql());
            SqliteParameterBinder.bind(statement, parameters);
            progress.checkStopped();

            if (!statement.execute()) {
                if (statements.changesAttachments()) {
                    catalog.attachmentsChanged();
                }
                var affected = command.writesRows()
                    ? OptionalLong.of(connection.getDatabase().changes()) : OptionalLong.empty();
                statement.close();

                return SqliteCursor.completed(connection, timeout, affected);
            }

            return SqliteCursor.open(connection, timeout, statement);
        } catch (SQLException e) {
            closeAfterFailure(statement, e);

            throw progress.failure(e);
        } catch (RuntimeException e) {
            closeAfterFailure(statement, e);

            throw e;
        }
    }

    private SqlCursor executeScript(List<Command> commands, Duration timeout) {
        var db = connection.getDatabase();
        var progress = new SqliteProgress(connection, timeout);
        long affected = 0;
        boolean transaction = false;

        try (progress) {
            db.exec("BEGIN", false);
            transaction = true;

            for (var command : commands) {
                affected += executeCommand(command, progress);
            }

            progress.checkStopped();
            db.exec("COMMIT", false);
            transaction = false;
        } catch (SQLException | RuntimeException error) {
            if (transaction) {
                rollback(error);
            }

            if (error instanceof SQLException sqlError) {
                throw progress.failure(sqlError);
            }

            throw (RuntimeException) error;
        }

        boolean writesRows = commands.stream().anyMatch(Command::writesRows);
        var count = writesRows ? OptionalLong.of(affected) : OptionalLong.empty();

        return SqliteCursor.completed(connection, timeout, count);
    }

    private long executeCommand(Command command, SqliteProgress progress) throws SQLException {
        progress.checkStopped();

        try (var statement = connection.prepareStatement(command.sql())) {
            if (statement.execute()) {
                try (var rows = statement.getResultSet()) {
                    while (rows.next()) {
                        progress.checkStopped();
                    }
                }
            }

            return command.writesRows() ? connection.getDatabase().changes() : 0;
        }
    }

    private void rollback(Exception error) {
        try {
            connection.getDatabase().exec("ROLLBACK", false);
        } catch (SQLException cleanup) {
            // SQLite может сама откатить транзакцию, например при INSERT OR ROLLBACK.
            if (SqliteErrors.noActiveTransaction(cleanup)) {
                return;
            }

            var failure = new ChangeOutcomeUnknownException("Не удалось подтвердить откат SQL-скрипта");
            failure.initCause(error);
            failure.addSuppressed(SqliteErrors.sqlFailure(cleanup));

            throw failure;
        }
    }

    private static void closeAfterFailure(@Nullable PreparedStatement statement, Exception failure) {
        if (statement == null) {
            return;
        }

        try {
            statement.close();
        } catch (SQLException e) {
            failure.addSuppressed(SqliteErrors.sqlFailure(e));
        }
    }
}
