package org.databasebrowser.core.application.services;

import java.util.List;
import java.util.OptionalLong;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.domain.sql.SqlCursor;

public final class SqlCursorService implements SqlCursor {
    private final DatabaseSession session;
    private final SqlCursor source;

    SqlCursorService(DatabaseSession session, SqlCursor source) {
        this.session = session;
        this.source = source;
    }

    @Override
    public List<String> columns() {
        return session.execute(adapter -> source.columns());
    }

    @Override
    public OptionalLong rowsAffected() {
        return session.execute(adapter -> source.rowsAffected());
    }

    @Override
    public SqlBatch fetch(int size) {
        if (size < 1) {
            throw new InvalidInputException("Размер порции должен быть положительным");
        }
        return session.execute(adapter -> {
            if (!session.isCurrent(this)) {
                return new SqlBatch(List.of(), true);
            }
            SqlBatch batch;
            try {
                batch = source.fetch(size);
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
        });
    }

    @Override
    public void close() {
        session.closeCursor(this);
    }

    void closeSource() {
        source.close();
    }
}
