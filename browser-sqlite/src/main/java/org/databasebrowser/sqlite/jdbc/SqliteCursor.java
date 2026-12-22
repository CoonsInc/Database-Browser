package org.databasebrowser.sqlite.jdbc;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;

import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.core.domain.sql.Row;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.domain.sql.SqlCursor;

import org.jspecify.annotations.Nullable;
import org.sqlite.SQLiteConnection;

final class SqliteCursor implements SqlCursor {

    private final SQLiteConnection connection;
    private final Duration timeout;
    private final List<String> columns;
    private final OptionalLong affected;
    private @Nullable PreparedStatement statement;
    private @Nullable ResultSet rows;
    private @Nullable SqliteTransactionManager.Operation write;
    private boolean started;
    private boolean hasRow;

    static SqliteCursor completed(SQLiteConnection connection, Duration timeout, OptionalLong affected) {
        return new SqliteCursor(connection, timeout, null, null, List.of(), affected);
    }

    static SqliteCursor open(SQLiteConnection connection, Duration timeout, PreparedStatement statement)
        throws SQLException {
        var rows = statement.getResultSet();
        var metadata = rows.getMetaData();
        List<String> columns = new ArrayList<>();

        for (int i = 1; i <= metadata.getColumnCount(); i++) {
            columns.add(metadata.getColumnLabel(i));
        }

        return new SqliteCursor(connection, timeout, statement, rows, columns, OptionalLong.empty());
    }

    private SqliteCursor(SQLiteConnection connection, Duration timeout,
        @Nullable PreparedStatement statement, @Nullable ResultSet rows,
        List<String> columns, OptionalLong affected) {
        this.connection = connection;
        this.timeout = timeout;
        this.statement = statement;
        this.rows = rows;
        this.columns = List.copyOf(columns);
        this.affected = affected;
    }

    void completeWriteOnClose(SqliteTransactionManager.Operation operation) {
        if (statement == null) operation.finish();
        else write = operation;
    }

    @Override
    public List<String> columns() {
        return columns;
    }

    @Override
    public OptionalLong rowsAffected() {
        return affected;
    }

    @Override
    public SqlBatch fetch(int size) {
        synchronized (connection) {
            if (size < 1) {
                throw new InvalidInputException("Размер порции должен быть положительным");
            }

            if (rows == null) {
                return new SqlBatch(List.of(), true);
            }

            try {
                var batch = readBatch(size);
                if (batch.complete()) close();
                return batch;
            } catch (RuntimeException error) {
                var operation = write;
                write = null;
                try {
                    close();
                } catch (RuntimeException cleanup) {
                    error.addSuppressed(cleanup);
                }
                throw operation == null ? error : operation.fail(error);
            }
        }
    }

    private SqlBatch readBatch(int size) {
        var progress = new SqliteProgress(connection, timeout);
        try (progress) {
            if (!started) {
                hasRow = advance(progress);
                started = true;
            }

            List<Row> batch = new ArrayList<>();

            while (hasRow && batch.size() < size) {
                var values = new ArrayList<Object>(columns.size());

                for (int position = 1; position <= columns.size(); position++) {
                    values.add(value(rows.getObject(position)));
                }

                batch.add(new Row(values));
                hasRow = advance(progress);
            }

            return new SqlBatch(batch, !hasRow);
        } catch (SQLException e) {
            throw progress.failure(e);
        }
    }

    private boolean advance(SqliteProgress progress) throws SQLException {
        progress.checkStopped();
        boolean available = rows.next();
        progress.checkStopped();

        return available;
    }

    private static Object value(Object value) {
        if (value instanceof Integer || value instanceof Long) {
            return BigDecimal.valueOf(((Number) value).longValue());
        }

        if (value instanceof Double number && Double.isFinite(number)) {
            return BigDecimal.valueOf(number);
        }

        if (value == null || value instanceof String || value instanceof byte[]) {
            return value;
        }

        throw new UnsupportedFeatureException("Неподдерживаемое значение SQLite");
    }

    @Override
    public void close() {
        synchronized (connection) {
            if (statement == null) {
                return;
            }

            var operation = write;
            write = null;
            try {
                statement.close();
            } catch (SQLException e) {
                var error = SqliteErrors.sqlFailure(e);
                throw operation == null ? error : operation.fail(error);
            } finally {
                statement = null;
                rows = null;
            }
            if (operation != null) operation.finish();
        }
    }
}
