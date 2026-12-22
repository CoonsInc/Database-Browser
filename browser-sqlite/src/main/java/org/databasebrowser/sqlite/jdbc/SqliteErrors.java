package org.databasebrowser.sqlite.jdbc;

import java.sql.SQLException;
import java.util.regex.Pattern;

import org.databasebrowser.core.domain.error.BusyTimeoutException;
import org.databasebrowser.core.domain.error.ConnectionException;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.FileAccessException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.error.SqlExecutionException;

import org.sqlite.SQLiteErrorCode;
import org.sqlite.SQLiteException;

/** Показывает краткое сообщение пользователю, оставляя исходную ошибку JDBC в cause. */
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

        CoreException result = switch (primaryCode(error)) {
            case SQLITE_BUSY, SQLITE_LOCKED -> new BusyTimeoutException("База SQLite занята", vendorCode, sqlState);
            case SQLITE_CONSTRAINT -> new SqlExecutionException(constraint(error), vendorCode, sqlState);
            case SQLITE_INTERRUPT -> new OperationCancelledException("Операция отменена", vendorCode, sqlState);
            case SQLITE_READONLY ->
                new SqlExecutionException("База SQLite открыта только для чтения", vendorCode, sqlState);
            case SQLITE_CANTOPEN, SQLITE_NOTADB, SQLITE_CORRUPT ->
                new ConnectionException("Не удалось открыть базу SQLite", vendorCode, sqlState);
            case SQLITE_IOERR, SQLITE_FULL ->
                new FileAccessException("Ошибка чтения или записи SQLite", vendorCode, sqlState);
            default -> connectionOperation
                ? new ConnectionException("SQLite не удалось выполнить операцию", vendorCode, sqlState)
                : new SqlExecutionException(queryMessage(error), vendorCode, sqlState);
        };
        return result.withCause(error);
    }

    // Не переносим текст команды, выражения CHECK или значения параметров в заголовок.
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N}_$. ,\\-]{1,160}");

    private static String objectName(SQLException error, String marker) {
        String text = String.valueOf(error.getMessage());
        int index = text.indexOf(marker);
        if (index < 0) return "";
        String name = text.substring(index + marker.length()).strip();
        if (name.endsWith(")")) name = name.substring(0, name.length() - 1);
        return NAME.matcher(name).matches() ? " «" + name + "»" : "";
    }

    private static String constraint(SQLException error) {
        // Xerial возвращает только основной код через SQLException.getErrorCode().
        if (!(error instanceof SQLiteException sqlite)) return "Нарушено ограничение SQLite";
        return switch (sqlite.getResultCode()) {
            case SQLITE_CONSTRAINT_PRIMARYKEY, SQLITE_CONSTRAINT_ROWID ->
                "Такой первичный ключ" + objectName(error, "constraint failed:") + " уже существует";
            case SQLITE_CONSTRAINT_UNIQUE ->
                "Значение или сочетание значений" + objectName(error, "constraint failed:") + " должно быть уникальным";
            case SQLITE_CONSTRAINT_NOTNULL ->
                "Заполните обязательный столбец" + objectName(error, "constraint failed:") + ". Значение NULL недопустимо";
            case SQLITE_CONSTRAINT_FOREIGNKEY ->
                "Нарушен внешний ключ. Проверьте наличие родительской строки и ссылок на неё";
            case SQLITE_CONSTRAINT_CHECK ->
                "Значения не удовлетворяют условию CHECK" + objectName(error, "constraint failed:");
            default -> "Нарушено ограничение SQLite";
        };
    }

    private static String queryMessage(SQLException error) {
        String message = String.valueOf(error.getMessage());
        if (message.contains("no such table:")) {
            return "Таблица или представление" + objectName(error, "no such table:") + " не найдены. Проверьте имя и схему";
        }
        if (message.contains("no such column:")) {
            return "Столбец" + objectName(error, "no such column:") + " не найден. Проверьте имя и псевдоним таблицы";
        }
        if (message.contains("syntax error") || message.contains("incomplete input")) {
            return "Синтаксическая ошибка SQL. Проверьте порядок команд, скобки и кавычки";
        }
        return "SQLite не удалось выполнить операцию";
    }
}
