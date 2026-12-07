package org.databasebrowser.core.application.services;

import java.util.List;
import java.util.OptionalLong;
import java.util.function.BooleanSupplier;
import org.databasebrowser.core.application.DatabaseServices;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.jspecify.annotations.Nullable;

public final class SqlCursorService implements AutoCloseable {
    private final DatabaseServices connection;
    private @Nullable SqlCursor current;

    public SqlCursorService(DatabaseServices connection) {
        this.connection = connection;
    }

    /** Вызывается под монитором подключения после закрытия предыдущего курсора. */
    SqlCursor open(SqlCursor cursor) {
        List<String> columns;
        OptionalLong rowsAffected;
        try {
            columns = List.copyOf(cursor.columns());
            rowsAffected = cursor.rowsAffected();
        } catch (RuntimeException | Error failure) {
            closeAfterFailure(cursor, failure);
            throw failure;
        }

        SqlCursor result = new SqlCursor() {
            @Override
            public List<String> columns() {
                return columns;
            }

            @Override
            public OptionalLong rowsAffected() {
                return rowsAffected;
            }

            @Override
            public SqlBatch fetch(int size, BooleanSupplier cancelled) {
                if (size < 1) {
                    throw new InvalidInputException("Размер порции должен быть положительным");
                }

                synchronized (connection) {
                    connection.startSql();
                    try {
                        if (current != this) {
                            return new SqlBatch(List.of(), true);
                        }
                        BooleanSupplier stop = () -> Thread.currentThread().isInterrupted() || cancelled.getAsBoolean();
                        SqlBatch batch;
                        try {
                            checkStopped(stop);
                            batch = cursor.fetch(size, stop);
                            checkStopped(stop);
                        } catch (RuntimeException | Error failure) {
                            closeAfterFailure(this, failure);
                            throw failure;
                        }
                        if (batch.complete()) {
                            close();
                        }
                        return batch;
                    } finally {
                        connection.finishSql();
                    }
                }
            }

            @Override
            public void close() {
                synchronized (connection) {
                    if (current == this) {
                        cursor.close();
                        current = null;
                    }
                }
            }
        };
        current = result;
        if (columns.isEmpty()) {
            close();
        }
        return result;
    }

    @Override
    public void close() {
        synchronized (connection) {
            if (current != null) {
                current.close();
            }
        }
    }

    private static void closeAfterFailure(SqlCursor cursor, Throwable failure) {
        try {
            cursor.close();
        } catch (RuntimeException | Error cleanup) {
            if (cleanup != failure) {
                failure.addSuppressed(cleanup);
            }
        }
    }

    private static void checkStopped(BooleanSupplier stopped) {
        if (stopped.getAsBoolean()) {
            throw new OperationCancelledException("Операция отменена");
        }
    }
}
