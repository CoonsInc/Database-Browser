package org.databasebrowser.sqlite.jdbc;

import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

import org.databasebrowser.core.domain.error.BusyTimeoutException;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.OperationCancelledException;

import org.jspecify.annotations.Nullable;
import org.sqlite.BusyHandler;
import org.sqlite.ProgressHandler;
import org.sqlite.SQLiteConnection;
import org.sqlite.SQLiteErrorCode;

final class SqliteProgress extends ProgressHandler implements AutoCloseable {

    private static final int PROGRESS_INSTRUCTION_INTERVAL = 1000;
    private static final int BUSY_RETRY_INTERVAL_MS = 10;

    private final SQLiteConnection connection;
    private final Duration timeout;
    private final long started = System.nanoTime();
    private final int busyTimeout;
    private final BooleanSupplier closing;

    SqliteProgress(SQLiteConnection connection, Duration timeout) {
        this(connection, timeout, true);
    }

    SqliteProgress(SQLiteConnection connection, Duration timeout, boolean manageBusyTimeout) {
        this(connection, timeout, manageBusyTimeout, () -> false);
    }

    SqliteProgress(SQLiteConnection connection, Duration timeout, boolean manageBusyTimeout, BooleanSupplier closing) {
        this.connection = connection;
        this.timeout = timeout;
        this.closing = closing;
        checkStopped();

        try {
            busyTimeout = manageBusyTimeout ? readBusyTimeout() : 0;
            ProgressHandler.setHandler(connection, PROGRESS_INSTRUCTION_INTERVAL, this);

            if (busyTimeout > 0) {
                try {
                    BusyHandler.setHandler(connection, busyHandler());
                } catch (SQLException error) {
                    try {
                        ProgressHandler.clearHandler(connection);
                    } catch (SQLException cleanup) {
                        error.addSuppressed(cleanup);
                    }

                    throw error;
                }
            }
        } catch (SQLException e) {
            throw failure(e);
        }
    }

    private int readBusyTimeout() throws SQLException {
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("PRAGMA busy_timeout")) {
            return rows.next() ? rows.getInt(1) : 0;
        }
    }

    private BusyHandler busyHandler() {
        return new BusyHandler() {
            private long waitingSince;

            @Override
            protected int callback(int previousAttempts) {
                long now = System.nanoTime();

                if (previousAttempts == 0) {
                    waitingSince = now;
                }

                long remaining = TimeUnit.MILLISECONDS.toNanos(busyTimeout) - (now - waitingSince);

                if (remaining <= 0 || cancelled() || timedOut()) {
                    return 0;
                }

                LockSupport.parkNanos(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(BUSY_RETRY_INTERVAL_MS)));

                return cancelled() || timedOut() ? 0 : 1;
            }
        };
    }

    void checkStopped() {
        checkStopped(null, null);
    }

    private void checkStopped(@Nullable Integer vendorCode, @Nullable String sqlState) {
        if (cancelled()) {
            throw new OperationCancelledException("Операция отменена", vendorCode, sqlState);
        }

        if (timedOut()) {
            throw new BusyTimeoutException("Истекло время выполнения SQL", vendorCode, sqlState);
        }
    }

    CoreException failure(SQLException error) {
        var code = SqliteErrors.primaryCode(error);

        if (code == SQLiteErrorCode.SQLITE_INTERRUPT || code == SQLiteErrorCode.SQLITE_BUSY
            || code == SQLiteErrorCode.SQLITE_LOCKED) {
            try {
                checkStopped(error.getErrorCode(), error.getSQLState());
            } catch (CoreException stopped) {
                return stopped.withCause(error);
            }
        }

        return SqliteErrors.sqlFailure(error);
    }

    private boolean cancelled() {
        return closing.getAsBoolean() || Thread.currentThread().isInterrupted();
    }

    private boolean timedOut() {
        return Duration.ofNanos(System.nanoTime() - started).compareTo(timeout) >= 0;
    }

    @Override
    protected int progress() {
        return cancelled() || timedOut() ? 1 : 0;
    }

    @Override
    public void close() throws SQLException {
        try {
            ProgressHandler.clearHandler(connection);
        } finally {
            if (busyTimeout > 0) {
                connection.getDatabase().busy_timeout(busyTimeout);
            }
        }
    }
}
