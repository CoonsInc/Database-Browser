package org.databasebrowser.sqlite.jdbc;

import java.sql.SQLException;

import org.databasebrowser.core.domain.error.ChangeOutcomeUnknownException;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.SqlExecutionException;
import org.databasebrowser.core.domain.sql.TransactionState;
import org.databasebrowser.core.port.TransactionManager;
import org.sqlite.SQLiteCommitListener;
import org.sqlite.SQLiteConnection;

import static org.databasebrowser.core.domain.sql.TransactionState.*;

/** Состояние режима не зависит от JDBC autoCommit, который сразу открывал бы следующую транзакцию. */
public final class SqliteTransactionManager implements TransactionManager {
    private final SQLiteConnection connection;
    private TransactionState state = AUTO_COMMIT;

    SqliteTransactionManager(SQLiteConnection connection) {
        this.connection = connection;
        connection.addCommitListener(new SQLiteCommitListener() {
            @Override public void onCommit() {
                // До возврата COMMIT ещё возможна ошибка записи.
            }

            @Override public void onRollback() {
                // SQLite может сама отменить всю транзакцию при конфликте или прерывании.
                if (state == MANUAL_ACTIVE) state = MANUAL_IDLE;
            }
        });
    }

    @Override
    public TransactionState state() {
        return state;
    }

    @Override
    public void setAutoCommit(boolean enabled) {
        if (state == MANUAL_ACTIVE && enabled) {
            throw new ConflictException("Сначала зафиксируйте или откатите изменения данных");
        }
        if (state != MANUAL_ACTIVE) state = enabled ? AUTO_COMMIT : MANUAL_IDLE;
    }

    @Override
    public void commit() {
        requireActive();
        try {
            exec("COMMIT");
            state = MANUAL_IDLE;
        } catch (SQLException e) {
            if (state == MANUAL_IDLE) {
                throw new ChangeOutcomeUnknownException("При фиксации SQLite откатила транзакцию").withCause(e);
            }
            switch (SqliteErrors.primaryCode(e)) {
                case SQLITE_BUSY, SQLITE_LOCKED, SQLITE_CONSTRAINT ->
                    throw new ChangeOutcomeUnknownException("Фиксация не выполнена. Транзакция осталась открытой").withCause(e);
                default -> throw unknown(e);
            }
        }
    }

    @Override
    public void rollback() {
        requireActive();
        try {
            exec("ROLLBACK");
            state = MANUAL_IDLE;
        } catch (SQLException e) {
            throw unknown(e);
        }
    }

    private void requireActive() {
        if (state != MANUAL_ACTIVE) throw new ConflictException("Нет открытой транзакции");
    }

    private void exec(String sql) throws SQLException {
        connection.getDatabase().exec(sql, false);
    }

    private ChangeOutcomeUnknownException unknown(Throwable cause) {
        state = UNKNOWN;
        var error = new ChangeOutcomeUnknownException("Состояние транзакции неизвестно. Переподключитесь к базе");
        error.initCause(cause);
        return error;
    }

    Operation startWrite() {
        boolean first = state == MANUAL_IDLE;
        try {
            if (first) {
                exec("BEGIN");
                state = MANUAL_ACTIVE;
            }
            requireActive();
            exec("SAVEPOINT browser_operation");
            return new Operation(first);
        } catch (SQLException e) {
            if (first && state == MANUAL_ACTIVE) {
                try {
                    rollback();
                } catch (RuntimeException cleanup) {
                    cleanup.addSuppressed(e);
                    throw cleanup;
                }
            }
            throw SqliteErrors.sqlFailure(e);
        }
    }

    /** Одна команда или весь скрипт. Для RETURNING живёт до закрытия курсора. */
    final class Operation {
        private final boolean first;

        private Operation(boolean first) {
            this.first = first;
        }

        void finish() {
            try {
                exec("RELEASE browser_operation");
            } catch (SQLException e) {
                throw fail(SqliteErrors.sqlFailure(e));
            }
        }

        RuntimeException fail(RuntimeException cause) {
            if (state == MANUAL_IDLE) {
                return new SqlExecutionException("SQLite откатила всю транзакцию. " + cause.getMessage()).withCause(cause);
            }
            try {
                if (first) {
                    exec("ROLLBACK");
                    state = MANUAL_IDLE;
                } else {
                    exec("ROLLBACK TO browser_operation");
                    exec("RELEASE browser_operation");
                }
                return cause;
            } catch (SQLException cleanup) {
                var error = unknown(cause);
                error.addSuppressed(cleanup);
                return error;
            }
        }
    }
}
