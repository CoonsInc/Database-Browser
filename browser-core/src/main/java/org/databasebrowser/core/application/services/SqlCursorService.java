package org.databasebrowser.core.application.services;

import java.util.List;
import org.databasebrowser.core.application.DatabaseServices;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.jspecify.annotations.Nullable;

public final class SqlCursorService implements AutoCloseable {
    private final DatabaseServices connection;
    private @Nullable SqlCursor current;

    public SqlCursorService(DatabaseServices connection) {
        this.connection = connection;
    }

    SqlCursor own(SqlCursor cursor) {
        current = cursor;
        return cursor;
    }

    public SqlBatch fetch(SqlCursor cursor, int size) {
        if (size < 1) {
            throw new InvalidInputException("Размер порции должен быть положительным");
        }
        synchronized (connection) {
            connection.checkOpen();
            if (cursor != current) {
                return new SqlBatch(List.of(), true);
            }
            SqlBatch batch;
            try {
                batch = cursor.fetch(size);
            } catch (RuntimeException | Error failure) {
                try {
                    close();
                } catch (RuntimeException | Error cleanup) {
                    if (cleanup != failure) {
                        failure.addSuppressed(cleanup);
                    }
                }
                throw failure;
            }
            if (batch.complete()) {
                close();
            }
            return batch;
        }
    }

    @Override
    public void close() {
        synchronized (connection) {
            if (current != null) {
                current.close();
                current = null;
            }
        }
    }
}
