package org.databasebrowser.sqlite.jdbc;

import java.sql.SQLException;
import java.time.Duration;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.sqlite.ProgressHandler;
import org.sqlite.SQLiteConnection;
import org.sqlite.SQLiteErrorCode;

final class SqliteProgress extends ProgressHandler implements AutoCloseable {
    private final SQLiteConnection connection;
    private final BooleanSupplier cancelled;
    private final Duration timeout;
    private final long started = System.nanoTime();

    SqliteProgress(SQLiteConnection connection, Duration timeout, BooleanSupplier cancelled) {
        this.connection = connection;
        this.timeout = timeout;
        this.cancelled = Objects.requireNonNull(cancelled);
        checkStopped();
        try {
            ProgressHandler.setHandler(connection, 1000, this);
        } catch (SQLException e) {
            throw failure(e);
        }
    }

    void checkStopped() {
        if (cancelled.getAsBoolean()) {
            throw new CoreException(ErrorCode.CANCELLED, "Операция отменена");
        }
        if (timedOut()) {
            throw new CoreException(ErrorCode.BUSY_TIMEOUT, "Истекло время выполнения SQL");
        }
    }

    CoreException failure(SQLException error) {
        int code = error.getErrorCode() & 0xff;
        if (code == SQLiteErrorCode.SQLITE_INTERRUPT.code || code == SQLiteErrorCode.SQLITE_BUSY.code
            || code == SQLiteErrorCode.SQLITE_LOCKED.code) {
            checkStopped();
        }
        return SqliteErrors.failure(error, ErrorCode.SQL);
    }

    private boolean timedOut() {
        return Duration.ofNanos(System.nanoTime() - started).compareTo(timeout) >= 0;
    }

    @Override
    protected int progress() {
        return cancelled.getAsBoolean() || timedOut() ? 1 : 0;
    }

    @Override
    public void close() throws SQLException {
        ProgressHandler.clearHandler(connection);
    }
}
