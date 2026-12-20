package org.databasebrowser.sqlite.jdbc;

import java.sql.SQLException;

import org.databasebrowser.core.domain.error.BusyTimeoutException;
import org.databasebrowser.core.domain.error.ConnectionException;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.FileAccessException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.error.SqlExecutionException;

import org.sqlite.SQLiteErrorCode;

/** Переводит ошибки JDBC без SQL, значений параметров и путей. */
public final class SqliteErrors {

    private static final int PRIMARY_CODE_MASK = 0xff;
    private static final String NO_TRANSACTION = "cannot rollback - no transaction is active";

    private SqliteErrors() {}

    public static SQLiteErrorCode primaryCode(SQLException error) {
        return SQLiteErrorCode.getErrorCode(error.getErrorCode() & PRIMARY_CODE_MASK);
    }

    static boolean noActiveTransaction(SQLException error) {
        return error.getErrorCode() == SQLiteErrorCode.SQLITE_ERROR.code
            && error.getMessage() != null && error.getMessage().contains(NO_TRANSACTION);
    }

    public static CoreException sqlFailure(SQLException error) {
        return translate(error, false);
    }

    public static CoreException connectionFailure(SQLException error) {
        return translate(error, true);
    }

    private static CoreException translate(SQLException error, boolean connectionOperation) {
        int vendorCode = error.getErrorCode();
        String sqlState = error.getSQLState();

        return switch (primaryCode(error)) {
            case SQLITE_BUSY, SQLITE_LOCKED -> new BusyTimeoutException("База SQLite занята", vendorCode, sqlState);
            case SQLITE_CONSTRAINT -> new SqlExecutionException("Нарушено ограничение SQLite", vendorCode, sqlState);
            case SQLITE_INTERRUPT -> new OperationCancelledException("Операция отменена", vendorCode, sqlState);
            case SQLITE_READONLY ->
                new SqlExecutionException("База SQLite открыта только для чтения", vendorCode, sqlState);
            case SQLITE_CANTOPEN, SQLITE_NOTADB, SQLITE_CORRUPT ->
                new ConnectionException("Не удалось открыть базу SQLite", vendorCode, sqlState);
            case SQLITE_IOERR, SQLITE_FULL ->
                new FileAccessException("Ошибка чтения или записи SQLite", vendorCode, sqlState);
            default -> connectionOperation
                ? new ConnectionException("SQLite не удалось выполнить операцию", vendorCode, sqlState)
                : new SqlExecutionException("SQLite не удалось выполнить операцию", vendorCode, sqlState);
        };
    }
}
