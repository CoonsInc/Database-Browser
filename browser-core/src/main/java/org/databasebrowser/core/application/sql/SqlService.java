package org.databasebrowser.core.application.sql;

import static org.databasebrowser.core.application.AdapterCalls.combine;
import static org.databasebrowser.core.application.AdapterCalls.run;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import org.databasebrowser.core.application.AdapterCalls;
import org.databasebrowser.core.application.session.SessionUseCases;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.error.ResourceNotFoundException;
import org.databasebrowser.core.domain.error.SessionClosedException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.core.domain.sql.PlanNode;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.databasebrowser.core.domain.sql.SqlOptions;
import org.databasebrowser.core.port.QueryPlanReader;
import org.databasebrowser.core.port.SqlExecutor;
import org.jspecify.annotations.Nullable;

public final class SqlService {
    private final SessionUseCases session;
    private final Supplier<SqlExecutor> executor;
    private final Supplier<QueryPlanReader> plans;
    private final Map<UUID, SqlOperation> operations = new ConcurrentHashMap<>();
    private final Map<UUID, SqlResultState> results = new LinkedHashMap<>();

    public SqlService(SessionUseCases session, Supplier<SqlExecutor> executor, Supplier<QueryPlanReader> plans) {
        this.session = session;
        this.executor = executor;
        this.plans = plans;
    }

    public UUID newOperationId() {
        UUID id = session.newId();
        operations.put(id, new SqlOperation());
        return id;
    }

    public SqlResult execute(UUID id, String sql, SqlOptions options, BooleanSupplier cancelled,
        @Nullable Object... parameters) {
        var operation = operation(id);
        return start(operation, cancelled, stop -> {
            validate(sql, options.timeout());
            checkBatchSize(options.initialBatchSize());
            if (options.atomic() && !session.capabilities().atomicSql()) {
                throw new UnsupportedFeatureException("Адаптер не поддерживает атомарное выполнение SQL");
            }
            checkStopped(stop);

            long started = System.nanoTime();
            UUID resultId = session.newId();
            var cursor = executor.get().query(sql, options.timeout(), options.atomic(), stop, copy(parameters));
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
            var capabilities = session.capabilities();
            if (!capabilities.queryPlan() || analyze && !capabilities.analyze()) {
                throw new UnsupportedFeatureException("Адаптер не поддерживает выбранный режим EXPLAIN");
            }
            checkStopped(stop);
            return List.copyOf(plans.get().explain(sql, timeout, analyze, stop, copy(parameters)));
        });
    }

    public boolean cancel(UUID id) {
        return operation(id).cancel();
    }

    public SqlBatch fetchRows(UUID id, int size, BooleanSupplier cancelled) {
        return session.work(() -> fetch(readable(id, false), size, cancelled));
    }

    public void closeResult(UUID id) {
        session.work(() -> {
            session.checkOwner(id);
            var state = results.get(id);
            if (state != null) {
                if (state.transferred && !state.closing) {
                    throw new ConflictException("Результат передан на экспорт");
                }
                close(state);
            }
            return null;
        });
    }

    /** Передаёт исключительное право чтения оставшихся строк владельцу курсора. */
    public SqlCursor remainingRows(UUID id) {
        return session.work(() -> {
            var state = readable(id, false);
            state.transferred = true;
            return new SqlCursor() {
                @Override
                public List<String> columns() {
                    return state.columns;
                }

                @Override
                public SqlBatch fetch(int size, BooleanSupplier cancelled) {
                    return session.work(() -> SqlService.this.fetch(readable(id, true), size, cancelled));
                }

                @Override
                public void close() {
                    if (!session.isClosing()) {
                        try {
                            session.work(() -> {
                                if (results.containsKey(id)) {
                                    SqlService.this.close(state);
                                }
                                return null;
                            });
                        } catch (SessionClosedException e) {
                            if (!session.isClosing()) {
                                throw e;
                            }
                        }
                    }
                }
            };
        });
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
        session.checkOwner(id);
        var operation = operations.get(id);
        if (operation == null) {
            throw new ResourceNotFoundException("SQL-операция не найдена");
        }
        return operation;
    }

    private <T> T start(SqlOperation operation, BooleanSupplier cancelled, Function<BooleanSupplier, T> action) {
        var active = operation.start();
        try {
            return session.work(() -> {
                BooleanSupplier stop = () -> active.get() || session.isClosing() || cancelled.getAsBoolean();
                checkStopped(stop);
                return action.apply(stop);
            });
        } finally {
            operation.finish(active);
        }
    }

    private SqlResultState readable(UUID id, boolean source) {
        session.checkOwner(id);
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
            return read(state, size, () -> active.get() || session.isClosing() || cancelled.getAsBoolean());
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
        var batch = AdapterCalls.call(() -> state.cursor.fetch(size, stopped));
        checkStopped(stopped);
        if (batch.complete()) {
            close(state);
        }
        return batch;
    }

    private void close(SqlResultState state) {
        state.closing = true;
        run(state.cursor::close);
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
}
