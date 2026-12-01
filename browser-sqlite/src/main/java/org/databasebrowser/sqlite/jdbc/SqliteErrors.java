package org.databasebrowser.sqlite.jdbc;

import java.sql.SQLException;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.sqlite.SQLiteErrorCode;

/** Переводит ошибки JDBC без SQL, значений параметров и путей. */
public final class SqliteErrors {
    private SqliteErrors() {}

    public static CoreException failure(SQLException error, ErrorCode fallback) {
        CoreException translated = switch (SQLiteErrorCode.getErrorCode(error.getErrorCode() & 0xff)) {
            case SQLITE_BUSY, SQLITE_LOCKED -> new CoreException(ErrorCode.BUSY_TIMEOUT, "База SQLite занята");
            case SQLITE_CONSTRAINT -> new CoreException(ErrorCode.CONSTRAINT, "Нарушено ограничение SQLite");
            case SQLITE_INTERRUPT -> new CoreException(ErrorCode.CANCELLED, "Операция отменена");
            case SQLITE_READONLY -> new CoreException(ErrorCode.SQL, "База SQLite открыта только для чтения");
            case SQLITE_CANTOPEN, SQLITE_NOTADB, SQLITE_CORRUPT ->
                new CoreException(ErrorCode.CONNECTION, "Не удалось открыть базу SQLite");
            case SQLITE_IOERR, SQLITE_FULL -> new CoreException(ErrorCode.IO, "Ошибка чтения или записи SQLite");
            default -> new CoreException(fallback, "SQLite не удалось выполнить операцию");
        };
        return new CoreException(translated.code(), translated.getMessage(), error.getErrorCode(), error.getSQLState());
    }
}
