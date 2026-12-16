package org.databasebrowser.core.application.services;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.databasebrowser.core.domain.error.SessionClosedException;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.databasebrowser.core.port.AdapterProvider;
import org.jspecify.annotations.Nullable;

/** Последовательный доступ к одному адаптеру и его активному курсору. */
public final class DatabaseSession implements AutoCloseable {
    private final AdapterProvider provider;
    private final Object lock = new Object();
    private volatile boolean closing;
    private volatile boolean closed;
    private boolean providerClosed;
    private @Nullable SqlCursorService current;

    public DatabaseSession(AdapterProvider provider) {
        this.provider = Objects.requireNonNull(provider);
    }

    <T> T execute(Function<AdapterProvider, T> operation) {
        synchronized (lock) {
            checkOpen();
            return operation.apply(provider);
        }
    }

    void run(Consumer<AdapterProvider> operation) {
        execute(adapter -> {
            operation.accept(adapter);
            return null;
        });
    }

    public boolean checkConnection() {
        return execute(AdapterProvider::checkConnection);
    }

    public boolean readOnly() {
        return execute(AdapterProvider::readOnly);
    }

    SqlCursorService openCursor(Supplier<SqlCursor> query) {
        assert Thread.holdsLock(lock);
        closeCursor();
        current = new SqlCursorService(this, query.get());
        return current;
    }

    boolean isCurrent(SqlCursorService cursor) {
        assert Thread.holdsLock(lock);
        return current == cursor;
    }

    void closeCursor(SqlCursorService cursor) {
        synchronized (lock) {
            if (isCurrent(cursor)) {
                closeCursor();
            }
        }
    }

    private void closeCursor() {
        if (current != null) {
            current.closeSource();
            current = null;
        }
    }

    public boolean isClosing() {
        return closing;
    }

    public boolean isClosed() {
        return closed;
    }

    private void checkOpen() {
        if (closing) {
            throw new SessionClosedException("Подключение закрывается или закрыто");
        }
    }

    @Override
    public void close() {
        closing = true;
        synchronized (lock) {
            if (closed) {
                return;
            }

            RuntimeException failure = null;
            try {
                closeCursor();
            } catch (RuntimeException e) {
                failure = e;
            }
            if (!providerClosed) {
                try {
                    provider.close();
                    providerClosed = true;
                } catch (RuntimeException e) {
                    if (failure == null) {
                        failure = e;
                    } else if (failure != e) {
                        failure.addSuppressed(e);
                    }
                }
            }

            if (failure != null) {
                throw failure;
            }
            closed = true;
        }
    }
}
