package org.databasebrowser.core.application.services;

import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;
import org.databasebrowser.core.domain.error.AdapterFailureException;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.plan.PlanNode;
import org.databasebrowser.core.port.ResultStorage;
import org.jspecify.annotations.Nullable;

public final class SqlService {
    private static final long CACHE_BYTES = 32L * 1024 * 1024;
    private final Supplier<ResultStorage> storageFactory;
    private final DatabaseSession session;

    public SqlService(DatabaseSession session) {
        this(session, ResultStorage::unavailable);
    }

    public SqlService(DatabaseSession session,
        Supplier<ResultStorage> storageFactory) {
        this.storageFactory = storageFactory;
        this.session = session;
    }

    public SqlCursorService execute(String sql, Duration timeout,
        @Nullable Object... parameters) {
        validate(sql, timeout);
        return session.execute(adapter -> {
            try {
                checkInterrupted();
                return session.openCursor(() -> adapter.sql().query(sql, timeout, parameters));
            } catch (CoreException error) {
                throw error;
            } catch (RuntimeException error) {
                throw new AdapterFailureException("Внутренняя ошибка адаптера").withCause(error);
            }
        });
    }

    /** Число строк при повторном выполнении SELECT. Исходный курсор остаётся открытым. */
    public long countRows(String selectSql, Duration timeout) {
        validate(selectSql, timeout);
        checkInterrupted();
        try {
            var count = session.execute(adapter -> {
                session.requireNoTransaction("Подсчёт строк недоступен до завершения транзакции");
                var executor = adapter.sql();
                String select = executor.singleSelect(selectSql);
                return executor.prepareReadOnlyScalar("SELECT COUNT(*) FROM (\n" + select + "\n)", timeout);
            });
            return count.getAsLong();
        } catch (CoreException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new AdapterFailureException("Ошибка адаптера при подсчёте строк").withCause(error);
        }
    }

    public QueryResult executePaged(String sql, Duration timeout, int pageSize, @Nullable Object... parameters) {
        if (pageSize < 1) {
            throw new InvalidInputException("Размер страницы должен быть положительным");
        }
        var cursor = execute(sql, timeout, parameters);
        try {
            var result = new QueryResult(cursor, pageSize, CACHE_BYTES, storageFactory);
            if (result.columns().isEmpty()) {
                cursor.close();
            }
            return result;
        } catch (RuntimeException | Error failure) {
            try {
                cursor.close();
            } catch (RuntimeException | Error cleanup) {
                if (cleanup != failure) {
                    failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        }
    }

    public List<PlanNode> explain(String sql, Duration timeout, boolean analyze,
        @Nullable Object... parameters) {
        validate(sql, timeout);
        return session.execute(adapter -> {
            try {
                checkInterrupted();
                return List.copyOf(adapter.queryPlans().explain(sql, timeout, analyze, parameters));
            } catch (CoreException error) {
                throw error;
            } catch (RuntimeException error) {
                throw new AdapterFailureException("Внутренняя ошибка адаптера").withCause(error);
            }
        });
    }

    private static void validate(String sql, Duration timeout) {
        if (sql == null || sql.isBlank() || timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new InvalidInputException("Укажите SQL и положительный таймаут");
        }
    }

    private static void checkInterrupted() {
        if (Thread.currentThread().isInterrupted()) {
            throw new OperationCancelledException("Операция отменена");
        }
    }
}
