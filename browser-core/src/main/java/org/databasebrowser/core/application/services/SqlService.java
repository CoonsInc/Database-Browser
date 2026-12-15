package org.databasebrowser.core.application.services;

import java.time.Duration;
import java.util.List;
import org.databasebrowser.core.domain.error.AdapterFailureException;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.plan.PlanNode;
import org.jspecify.annotations.Nullable;

public final class SqlService {
    private final DatabaseSession session;

    public SqlService(DatabaseSession session) {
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
                throw new AdapterFailureException("Внутренняя ошибка адаптера");
            }
        });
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
                throw new AdapterFailureException("Внутренняя ошибка адаптера");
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
