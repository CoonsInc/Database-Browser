package org.databasebrowser.core.application.services;

import java.time.Duration;
import java.util.List;
import org.databasebrowser.core.application.DatabaseServices;
import org.databasebrowser.core.domain.error.AdapterFailureException;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.plan.PlanNode;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.databasebrowser.core.port.AdapterProvider;
import org.jspecify.annotations.Nullable;

public final class SqlService {
    private final DatabaseServices connection;
    private final AdapterProvider adapter;
    private final SqlCursorService cursors;

    public SqlService(DatabaseServices connection, AdapterProvider adapter, SqlCursorService cursors) {
        this.connection = connection;
        this.adapter = adapter;
        this.cursors = cursors;
    }

    public SqlCursorService cursors() {
        return cursors;
    }

    public SqlCursor execute(String sql, Duration timeout,
        @Nullable Object... parameters) {
        validate(sql, timeout);
        synchronized (connection) {
            connection.checkOpen();
            try {
                checkInterrupted();
                cursors.close();
                return cursors.own(adapter.sql().query(sql, timeout, parameters));
            } catch (CoreException error) {
                throw error;
            } catch (RuntimeException error) {
                throw new AdapterFailureException("Внутренняя ошибка адаптера");
            }
        }
    }

    public List<PlanNode> explain(String sql, Duration timeout, boolean analyze,
        @Nullable Object... parameters) {
        validate(sql, timeout);
        synchronized (connection) {
            connection.checkOpen();
            try {
                checkInterrupted();
                return List.copyOf(adapter.queryPlans().explain(sql, timeout, analyze, parameters));
            } catch (CoreException error) {
                throw error;
            } catch (RuntimeException error) {
                throw new AdapterFailureException("Внутренняя ошибка адаптера");
            }
        }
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
