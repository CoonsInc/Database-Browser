package org.databasebrowser.sqlite.jdbc;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.temporal.TemporalAccessor;

import org.databasebrowser.core.domain.error.InvalidInputException;

import org.jspecify.annotations.Nullable;

final class SqliteParameterBinder {

    private SqliteParameterBinder() {}

    static void bind(PreparedStatement statement, @Nullable Object[] parameters) throws SQLException {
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
                throw new InvalidInputException("Число вне диапазона SQLite").withCause(e);
            }

            statement.setDouble(position, number);
        }
    }
}
