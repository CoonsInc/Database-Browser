package org.databasebrowser.core.application.services;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.databasebrowser.core.domain.error.ChangeOutcomeUnknownException;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.SessionClosedException;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.databasebrowser.core.domain.sql.TransactionState;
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
            if (provider.transactions().state() == TransactionState.UNKNOWN) {
                throw new ChangeOutcomeUnknownException("Состояние транзакции неизвестно. Переподключитесь к базе");
            }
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

    TransactionState transactionState() {
        synchronized (lock) {
            checkOpen();
            return provider.transactions().state();
        }
    }

    void requireNoTransaction(String message) {
        if (transactionState() == TransactionState.MANUAL_ACTIVE) {
            throw new ConflictException(message);
        }
    }

    void closeCursor() {
        assert Thread.holdsLock(lock);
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
        closeWithReport();
    }

    public boolean closeWithReport() {
        closing = true;
        synchronized (lock) {
            if (closed) {
                return false;
            }

            RuntimeException failure = null;
            try {
                closeCursor();
            } catch (RuntimeException e) {
                failure = e;
            }
            boolean rolledBack = false;
            if (!providerClosed) {
                try {
                    var transactions = provider.transactions();
                    if (transactions.state() == TransactionState.MANUAL_ACTIVE) {
                        transactions.rollback();
                        rolledBack = true;
                    } else if (transactions.state() == TransactionState.UNKNOWN) {
                        throw new ChangeOutcomeUnknownException("Не удалось подтвердить результат транзакции при закрытии");
                    }
                } catch (RuntimeException e) {
                    if (failure == null) failure = e;
                    else failure.addSuppressed(e);
                }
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

            closed = providerClosed && current == null;
            if (failure != null) {
                throw failure;
            }
            return rolledBack;
        }
    }
}
