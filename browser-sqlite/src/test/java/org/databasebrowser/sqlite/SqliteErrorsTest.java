package org.databasebrowser.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.sql.SQLException;

import org.databasebrowser.core.domain.error.ConnectionException;
import org.databasebrowser.core.domain.error.SqlExecutionException;
import org.databasebrowser.sqlite.jdbc.SqliteErrors;

import org.junit.jupiter.api.Test;
import org.sqlite.SQLiteErrorCode;

class SqliteErrorsTest {

    @Test
    void preservesExtendedDiagnosticsInTheTypedFailure() {
        var jdbc = new SQLException("private driver details", "23505", SQLiteErrorCode.SQLITE_CONSTRAINT_UNIQUE.code);

        var failure = assertInstanceOf(SqlExecutionException.class, SqliteErrors.sqlFailure(jdbc));

        assertEquals(jdbc.getErrorCode(), failure.vendorCode());
        assertEquals(jdbc.getSQLState(), failure.sqlState());
        assertEquals("Нарушено ограничение SQLite", failure.getMessage());
    }

    @Test
    void choosesTheFallbackTypeByOperation() {
        var jdbc = new SQLException("private driver details", "HY000", SQLiteErrorCode.SQLITE_ERROR.code);

        assertInstanceOf(SqlExecutionException.class, SqliteErrors.sqlFailure(jdbc));
        assertInstanceOf(ConnectionException.class, SqliteErrors.connectionFailure(jdbc));
    }
}
