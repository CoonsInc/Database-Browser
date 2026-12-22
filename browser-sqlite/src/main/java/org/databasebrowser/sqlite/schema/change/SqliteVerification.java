package org.databasebrowser.sqlite.schema.change;

import static org.databasebrowser.sqlite.schema.change.SqliteConstraintChecks.qualified;
import static org.databasebrowser.sqlite.sql.SqliteIdentifiers.quoteIdentifier;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

import org.databasebrowser.core.domain.SchemaChangeDraft;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.SqlExecutionException;
import org.databasebrowser.sqlite.jdbc.SqliteErrors;
import org.jspecify.annotations.Nullable;
import org.sqlite.SQLiteErrorCode;

/** План содержит только текст проверок, без подключения и снимка базы. */
record SqliteVerification(String ddl, String target, List<Check> checks,
    SqliteTableRebuild.@Nullable Plan rebuild) implements SchemaChangeDraft.Verification {
    SqliteVerification {
        checks = List.copyOf(checks);
    }

    record Check(String object, String sql, int expectedColumns) {
        static Check select(String schema, String name, String object, int columns) {
            return new Check(object, "SELECT * FROM " + qualified(schema, name) + " LIMIT 0", columns);
        }

        static Check insert(String schema, String table, String object) {
            return new Check(object, "EXPLAIN INSERT INTO " + qualified(schema, table) + " DEFAULT VALUES", 0);
        }

        static Check foreignKeys(String schema, String table) {
            // Для DROP INDEX проверяем доступность родительского ключа без обхода строк и компиляции триггеров.
            return new Check("внешний ключ таблицы " + table, "EXPLAIN PRAGMA " + quoteIdentifier(schema)
                + ".foreign_key_check(" + quoteIdentifier(table) + ")", 0);
        }

        void compile(Connection connection) throws SQLException {
            try (var statement = connection.prepareStatement(sql)) {
                if (expectedColumns > 0 && statement.getMetaData().getColumnCount() != expectedColumns) {
                    throw new InvalidInputException("Нельзя изменить " + object + ". Проверьте число столбцов результата");
                }
            }
        }
    }

    void verify(Connection connection) {
        for (var check : checks) {
            try {
                check.compile(connection);
            } catch (SQLException e) {
                throw failure(check.object(), e);
            }
        }
    }

    static CoreException failure(String target, SQLException error) {
        if (SqliteErrors.primaryCode(error) == SQLiteErrorCode.SQLITE_ERROR
            || SqliteErrors.primaryCode(error) == SQLiteErrorCode.SQLITE_CONSTRAINT) {
            return new SqlExecutionException(SqliteChangeValidator.diagnostic(target, error),
                error.getErrorCode(), error.getSQLState());
        }
        return SqliteErrors.sqlFailure(error);
    }
}
