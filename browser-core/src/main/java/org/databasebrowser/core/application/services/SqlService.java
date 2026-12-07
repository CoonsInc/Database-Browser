package org.databasebrowser.core.application.services;

import static org.databasebrowser.core.application.CleanupFailures.combine;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.databasebrowser.core.application.DatabaseServices;
import org.databasebrowser.core.application.sql.SqlResult;
import org.databasebrowser.core.domain.error.AdapterFailureException;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.error.ResourceNotFoundException;
import org.databasebrowser.core.domain.plan.PlanNode;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.databasebrowser.core.domain.sql.SqlOptions;
import org.databasebrowser.core.port.AdapterProvider;
import org.jspecify.annotations.Nullable;

public final class SqlService {
    private final DatabaseServices connection;
    private final AdapterProvider adapter;
    private final Map<UUID, SqlOperation> operations = new ConcurrentHashMap<>();
    private final Map<UUID, SqlResultState> results = new LinkedHashMap<>();

    public SqlService(DatabaseServices connection, AdapterProvider adapter) {
        this.connection = connection;
        this.adapter = adapter;
    }

    public UUID newOperationId() {
        connection.checkOpen();
        UUID id = UUID.randomUUID();
        operations.put(id, new SqlOperation());
        if (connection.isClosing()) {
            operations.remove(id);
            connection.checkOpen();
        }
        return id;
    }

    public SqlResult execute(UUID id, String sql, SqlOptions options, BooleanSupplier cancelled,
        @Nullable Object... parameters) {
        var operation = operation(id);
        return start(operation, cancelled, stop -> {
            validate(sql, options.timeout());
            checkBatchSize(options.initialBatchSize());
            checkStopped(stop);

            long started = System.nanoTime();
            UUID resultId = UUID.randomUUID();
            var cursor = adapter.sql().query(sql, options.timeout(), options.atomic(), stop, copy(parameters));
            var state = new SqlResultState(resultId, cursor, operation);
            results.put(resultId, state);
            try {
                state.columns = List.copyOf(cursor.columns());
                var affected = cursor.rowsAffected();
                SqlBatch batch;
                if (state.columns.isEmpty()) {
                    close(state);
                    batch = new SqlBatch(List.of(), true);
                } else {
                    batch = read(state, options.initialBatchSize(), stop);
                }
                return new SqlResult(batch.complete() ? Optional.empty() : Optional.of(resultId),
                    state.columns, batch, affected, Duration.ofNanos(System.nanoTime() - started));
            } catch (RuntimeException e) {
                if (!state.closing) {
                    closeAfterFailure(state, e);
                }
                throw e;
            }
        });
    }

    public List<PlanNode> explain(UUID id, String sql, Duration timeout, boolean analyze,
        BooleanSupplier cancelled, @Nullable Object... parameters) {
        return start(operation(id), cancelled, stop -> {
            validate(sql, timeout);
            checkStopped(stop);
            return List.copyOf(adapter.queryPlans().explain(sql, timeout, analyze, stop, copy(parameters)));
        });
    }

    public boolean cancel(UUID id) {
        return operation(id).cancel();
    }

    public SqlBatch fetchRows(UUID id, int size, BooleanSupplier cancelled) {
        synchronized (connection) {
            connection.checkOpen();
            return fetch(readable(id, false), size, cancelled);
        }
    }

    public void closeResult(UUID id) {
        synchronized (connection) {
            connection.checkOpen();
            var state = results.get(id);
            if (state != null) {
                if (state.transferred && !state.closing) {
                    throw new ConflictException("Результат передан на экспорт");
                }
                close(state);
            }
        }
    }

    /** Передаёт исключительное право чтения оставшихся строк владельцу курсора. */
    public SqlCursor remainingRows(UUID id) {
        synchronized (connection) {
            connection.checkOpen();
            var state = readable(id, false);
            state.transferred = true;
            return new SqlCursor() {
                @Override
                public List<String> columns() {
                    return state.columns;
                }

                @Override
                public SqlBatch fetch(int size, BooleanSupplier cancelled) {
                    synchronized (connection) {
                        connection.checkOpen();
                        return SqlService.this.fetch(readable(id, true), size, cancelled);
                    }
                }

                @Override
                public void close() {
                    synchronized (connection) {
                        if (!connection.isClosing() && results.containsKey(id)) {
                            SqlService.this.close(state);
                        }
                    }
                }
            };
        }
    }

    public void closeResources() {
        RuntimeException failure = null;
        for (var state : List.copyOf(results.values())) {
            try {
                close(state);
            } catch (RuntimeException e) {
                failure = combine(failure, e);
            }
        }
        operations.clear();
        if (failure != null) {
            throw failure;
        }
    }

    private SqlOperation operation(UUID id) {
        connection.checkOpen();
        var operation = id == null ? null : operations.get(id);
        if (operation == null) {
            throw new ResourceNotFoundException("SQL-операция не найдена");
        }
        return operation;
    }

    private <T> T start(SqlOperation operation, BooleanSupplier cancelled, Function<BooleanSupplier, T> action) {
        var active = operation.start();
        try {
            synchronized (connection) {
                connection.checkOpen();
                BooleanSupplier stop = () -> active.get() || connection.isClosing() || cancelled.getAsBoolean();
                checkStopped(stop);
                try {
                    return action.apply(stop);
                } catch (CoreException error) {
                    throw error;
                } catch (RuntimeException error) {
                    throw new AdapterFailureException("Внутренняя ошибка адаптера");
                }
            }
        } finally {
            operation.finish(active);
        }
    }

    private SqlResultState readable(UUID id, boolean source) {
        connection.checkOpen();
        var state = results.get(id);
        if (state == null || state.closing) {
            throw new ResourceNotFoundException("Результат запроса закрыт");
        }
        if (state.transferred != source) {
            throw new ConflictException("Результат передан на экспорт");
        }
        return state;
    }

    private SqlBatch fetch(SqlResultState state, int size, BooleanSupplier cancelled) {
        checkBatchSize(size);
        var active = state.operation.startFetch();
        try {
            return read(state, size, () -> active.get() || connection.isClosing() || cancelled.getAsBoolean());
        } catch (RuntimeException e) {
            if (!state.closing) {
                closeAfterFailure(state, e);
            }
            throw e;
        } finally {
            state.operation.finish(active);
        }
    }

    private SqlBatch read(SqlResultState state, int size, BooleanSupplier stopped) {
        checkStopped(stopped);
        var batch = state.cursor.fetch(size, stopped);
        checkStopped(stopped);
        if (batch.complete()) {
            close(state);
        }
        return batch;
    }

    private void close(SqlResultState state) {
        state.closing = true;
        state.cursor.close();
        results.remove(state.id);
    }

    private void closeAfterFailure(SqlResultState state, RuntimeException failure) {
        try {
            close(state);
        } catch (RuntimeException cleanup) {
            combine(failure, cleanup);
        }
    }

    private static void validate(String sql, Duration timeout) {
        if (sql == null || sql.isBlank() || timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new InvalidInputException("Укажите SQL и положительный таймаут");
        }
    }

    private static void checkBatchSize(int size) {
        if (size < 1) {
            throw new InvalidInputException("Размер порции должен быть положительным");
        }
    }

    private static void checkStopped(BooleanSupplier stopped) {
        if (stopped.getAsBoolean()) {
            throw new OperationCancelledException("Операция отменена");
        }
    }

    private static Object[] copy(Object[] parameters) {
        var copy = parameters.clone();
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] instanceof byte[] bytes) {
                copy[i] = bytes.clone();
            }
        }
        return copy;
    }

    private static final class SqlOperation {
        private AtomicBoolean active = new AtomicBoolean();
        private boolean started;

        synchronized AtomicBoolean start() {
            if (started) {
                throw new ConflictException("Идентификатор SQL-операции уже использован");
            }
            started = true;
            return active;
        }

        synchronized AtomicBoolean startFetch() {
            active = new AtomicBoolean();
            return active;
        }

        synchronized void finish(AtomicBoolean signal) {
            if (active == signal) {
                active = null;
            }
        }

        synchronized boolean cancel() {
            return active != null && !active.getAndSet(true);
        }
    }

    private static final class SqlResultState {
        final UUID id;
        final SqlCursor cursor;
        final SqlOperation operation;
        List<String> columns;
        boolean transferred;
        boolean closing;

        SqlResultState(UUID id, SqlCursor cursor, SqlOperation operation) {
            this.id = id;
            this.cursor = cursor;
            this.operation = operation;
        }
    }
}
