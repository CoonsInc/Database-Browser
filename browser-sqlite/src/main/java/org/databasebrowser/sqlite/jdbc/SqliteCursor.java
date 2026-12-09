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
import org.sqlite.SQLiteConnection;

final class SqliteCursor implements SqlCursor {
    private final SQLiteConnection connection;
    private final Duration timeout;
    private final List<String> columns;
    private final OptionalLong affected;
    private PreparedStatement statement;
    private ResultSet rows;
    private boolean started;
    private boolean hasRow;

    SqliteCursor(SQLiteConnection connection, Duration timeout, PreparedStatement statement, ResultSet rows,
        List<String> columns, OptionalLong affected) {
        this.connection = connection;
        this.timeout = timeout;
        this.statement = statement;
        this.rows = rows;
        this.columns = List.copyOf(columns);
        this.affected = affected;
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
                if (!hasRow) {
                    close();
                }
                return new SqlBatch(batch, !hasRow);
            } catch (SQLException e) {
                throw progress.failure(e);
            }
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
            try {
                statement.close();
                statement = null;
                rows = null;
            } catch (SQLException e) {
                throw SqliteErrors.sqlFailure(e);
            }
        }
    }
}
