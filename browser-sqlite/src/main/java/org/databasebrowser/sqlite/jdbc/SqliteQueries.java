package org.databasebrowser.sqlite.jdbc;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.databasebrowser.core.port.SqlExecutor;
import org.databasebrowser.sqlite.sql.SqliteSql;
import org.jspecify.annotations.Nullable;
import org.sqlite.SQLiteConnection;

public final class SqliteQueries implements SqlExecutor {
    private final SQLiteConnection connection;

    public SqliteQueries(SQLiteConnection connection) {
        this.connection = connection;
    }

    @Override
    public SqlCursor query(String sql, Duration timeout,
        @Nullable Object... parameters) {
        synchronized (connection) {
            boolean writesRows = SqliteSql.validateSingleStatement(sql);
            PreparedStatement statement = null;

            try {
                statement = connection.prepareStatement(sql);
                bind(statement, parameters);
                if (!statement.execute()) {
                    var affected = writesRows ? OptionalLong.of(connection.getDatabase().changes()) : OptionalLong.empty();
                    statement.close();
                    return new SqliteCursor(connection, null, null, List.of(), affected);
                }

                var rows = statement.getResultSet();
                var metadata = rows.getMetaData();
                List<String> columns = new ArrayList<>();
                for (int i = 1; i <= metadata.getColumnCount(); i++) {
                    columns.add(metadata.getColumnLabel(i));
                }
                return new SqliteCursor(connection, statement, rows, columns, OptionalLong.empty());
            } catch (SQLException e) {
                closeAfterFailure(statement, e);
                throw SqliteErrors.sqlFailure(e);
            } catch (RuntimeException e) {
                closeAfterFailure(statement, e);
                throw e;
            }
        }
    }

    private static void bind(PreparedStatement statement, @Nullable Object[] parameters) throws SQLException {
        if (statement.getParameterMetaData().getParameterCount() != parameters.length) {
            throw new InvalidInputException("Количество параметров SQL не совпадает");
        }
        for (int i = 0; i < parameters.length; i++) {
            Object value = parameters[i];
            int position = i + 1;
            if (value instanceof BigDecimal decimal) {
                bindNumber(statement, position, decimal);
            } else if (value instanceof BigInteger integer) {
                bindNumber(statement, position, new BigDecimal(integer));
            } else if (value instanceof TemporalAccessor temporal) {
                statement.setString(position, temporal.toString());
            } else if (value == null || value instanceof String || value instanceof byte[]
                || value instanceof Boolean || value instanceof Byte || value instanceof Short
                || value instanceof Integer || value instanceof Long
                || value instanceof Double real && Double.isFinite(real)
                || value instanceof Float single && Float.isFinite(single)) {
                statement.setObject(position, value);
            } else {
                throw new InvalidInputException("Неподдерживаемый тип параметра SQL");
            }
        }
    }

    private static void bindNumber(PreparedStatement statement, int position, BigDecimal value) throws SQLException {
        try {
            statement.setLong(position, value.longValueExact());
        } catch (ArithmeticException e) {
            double number = value.doubleValue();
            if (!Double.isFinite(number) || number == 0 && value.signum() != 0) {
                throw new InvalidInputException("Число вне диапазона SQLite");
            }
            statement.setDouble(position, number);
        }
    }

    private static void closeAfterFailure(PreparedStatement statement, Exception failure) {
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
