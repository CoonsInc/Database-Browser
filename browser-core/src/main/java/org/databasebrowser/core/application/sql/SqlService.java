package org.databasebrowser.core.application.sql;

import static org.databasebrowser.core.application.AdapterCalls.safely;
import static org.databasebrowser.core.application.AdapterCalls.safelyRun;
import static org.databasebrowser.core.domain.error.Errors.error;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.databasebrowser.core.application.session.SessionRegistry;
import org.databasebrowser.core.application.session.SessionRegistry.SessionState;
import org.databasebrowser.core.domain.connection.Capabilities;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.databasebrowser.core.domain.export.RowScope;
import org.databasebrowser.core.domain.export.RowSource;
import org.databasebrowser.core.domain.id.OperationId;
import org.databasebrowser.core.domain.id.ResultId;
import org.databasebrowser.core.domain.id.SessionId;
import org.databasebrowser.core.domain.plan.ExplainMode;
import org.databasebrowser.core.domain.plan.QueryPlan;
import org.databasebrowser.core.domain.sql.CancelResult;
import org.databasebrowser.core.domain.sql.SqlOptions;
import org.databasebrowser.core.domain.sql.SqlParameter;
import org.databasebrowser.core.domain.sql.SqlRequest;
import org.databasebrowser.core.domain.sql.result.ResultColumn;
import org.databasebrowser.core.domain.sql.result.RowBatch;
import org.databasebrowser.core.domain.sql.result.SqlExecution;
import org.databasebrowser.core.port.SqlExecutionPort;

/** Выполняет SQL и EXPLAIN в одном подключении, управляет отменой и курсорами. */
public final class SqlService {
    private final SessionId sessionId;
    private final Factory shared;

    private SqlService(SessionId sessionId, Factory shared) {
        this.sessionId = sessionId;
        this.shared = shared;
    }

    /** Закрепляет идентификатор операции за подключением до запуска. */
    public OperationId newOperationId() {
        OperationId id;
        do {
            id = new OperationId(UUID.randomUUID());
        } while (shared.operations.putIfAbsent(id, new SqlActivity(sessionId)) != null);
        return id;
    }

    /** Выполняет SQL и возвращает первую порцию или результат команды. */
    public SqlExecution execute(SqlRequest request) {
        return runSql(request, (state, activity, capabilities) ->
            activity.run(state, request.operationId(), () -> {
                SqlExecution execution = state.ports().sql().execute(sessionId, request);
                registerResult(activity, execution);

                return execution;
            }));
    }

    /** Запрашивает EXPLAIN с учётом возможностей сессии. */
    public QueryPlan explain(SqlRequest request, ExplainMode mode) {
        if (mode == null) {
            throw error(ErrorCode.INVALID_INPUT, "Explain mode is required");
        }

        return runSql(request, (state, activity, capabilities) -> {
            if (!capabilities.queryPlan() || mode == ExplainMode.ANALYZE && !capabilities.analyze()) {
                throw error(ErrorCode.UNSUPPORTED, "Query plan mode unsupported");
            }

            return activity.run(state, request.operationId(),
                () -> state.ports().plans().explain(sessionId, request, mode));
        });
    }

    /** Запрашивает отмену SQL, EXPLAIN или догрузки по идентификатору запроса. */
    public CancelResult cancel(OperationId operation) {
        shared.sessions.requireKnown(sessionId);
        if (operation == null) {
            throw error(ErrorCode.INVALID_INPUT, "Operation ID is required");
        }

        SqlActivity activity = shared.operations.get(operation);
        return activity == null ? CancelResult.NOT_ACTIVE : activity.cancel(sessionId);
    }

    /** Дочитывает следующую порцию из результата выбранной сессии. */
    public RowBatch fetchRows(ResultId result, int size) {
        return shared.sessions.work(sessionId, state -> fetchRows(state, result, size));
    }

    /** Освобождает курсор результата. */
    public void closeResult(ResultId result) {
        shared.sessions.work(sessionId, state -> {
            closeResult(state, result);
            return null;
        });
    }

    /** Передаёт источнику ещё не прочитанные строки результата. */
    public RowSource remainingRows(ResultId result) {
        return shared.sessions.work(sessionId, state -> transferResult(state, result));
    }

    /** Регистрирует операцию, проверяет возможности и запускает действие. */
    private <T> T runSql(SqlRequest request, Statement<T> action) {
        validateSqlRequest(request);
        shared.sessions.requireKnown(sessionId);

        SqlActivity activity = shared.operations.computeIfAbsent(request.operationId(),
            id -> new SqlActivity(sessionId));
        activity.submit(sessionId);

        try {
            return shared.sessions.work(sessionId, state -> {
                activity.checkPendingCancellation();
                Capabilities capabilities = state.ports().info().getCapabilities(sessionId);
                activity.checkPendingCancellation();
                validateCapabilities(capabilities, request.options());

                return action.run(state, activity, capabilities);
            });
        } finally {
            activity.endSubmission();
        }
    }

    /** Проверяет режим выполнения и транзакционную политику. */
    private static void validateCapabilities(Capabilities capabilities, SqlOptions options) {
        if (!capabilities.executionModes().contains(options.mode())
            || !capabilities.transactions().contains(options.transaction())) {
            throw error(ErrorCode.UNSUPPORTED, "Unsupported execution or transaction mode");
        }
    }

    /** Проверяет параметры запроса до вызова адаптера. */
    private static void validateSqlRequest(SqlRequest request) {
        if (request == null || request.operationId() == null || request.sql() == null
            || request.sql().isBlank() || request.options() == null) {
            throw error(ErrorCode.INVALID_INPUT, "SQL, operation ID and options are required");
        }

        SqlOptions options = request.options();
        if (options.mode() == null || options.transaction() == null || options.initialBatchSize() < 1
            || options.timeout() == null || options.timeout().isNegative()) {
            throw error(ErrorCode.INVALID_INPUT, "Invalid SQL options");
        }

        Set<Integer> positions = new HashSet<>();
        for (SqlParameter parameter : request.parameters()) {
            if (parameter.position() < 1 || !positions.add(parameter.position())) {
                throw error(ErrorCode.INVALID_INPUT, "Parameter positions must be positive and unique");
            }
        }
    }

    /** Закрепляет открытый результат за его сессией и операцией. */
    private void registerResult(SqlActivity activity, SqlExecution execution) {
        execution.result().ifPresent(id -> {
            Cursor cursor = new Cursor(sessionId, activity, execution.columns(),
                execution.firstBatch().complete());
            if (shared.owners.putIfAbsent(id, sessionId) != null) {
                throw error(ErrorCode.INTERNAL, "Adapter reused result ID");
            }

            shared.cursors.put(id, cursor);
        });
    }

    /** Проверяет состояние курсора перед чтением из интерфейса. */
    private RowBatch fetchRows(SessionState session, ResultId id, int size) {
        Cursor cursor = findResult(id);
        if (cursor == null || cursor.closing) {
            throw error(ErrorCode.NOT_FOUND, "Result is closed");
        }
        if (cursor.transferred) {
            throw error(ErrorCode.CONFLICT, "Result is owned by CSV source");
        }

        return readBatch(session, id, cursor, size);
    }

    /** Закрывает курсор или повторяет очистку после сбоя. */
    private void closeResult(SessionState session, ResultId id) {
        Cursor cursor = findResult(id);
        if (cursor == null) {
            return;
        }
        if (cursor.transferred && !cursor.closing) {
            throw error(ErrorCode.CONFLICT, "Result is owned by CSV source");
        }

        releaseResult(session, id, cursor);
    }

    /** Передаёт курсор в исключительное владение источнику строк. */
    private RowSource transferResult(SessionState session, ResultId id) {
        Cursor cursor = findResult(id);
        if (cursor == null || cursor.closing || cursor.transferred) {
            throw error(ErrorCode.CONFLICT, "Result unavailable for transfer");
        }

        cursor.transferred = true;
        return new TransferredRows(session, id, cursor);
    }

    /** Находит открытый курсор и проверяет его сессию. */
    private Cursor findResult(ResultId id) {
        SessionId owner = id == null ? null : shared.owners.get(id);
        if (owner == null) {
            throw error(ErrorCode.NOT_FOUND, "Unknown result");
        }
        if (!owner.equals(sessionId)) {
            throw error(ErrorCode.WRONG_SESSION, "Result belongs to another session");
        }

        return shared.cursors.get(id);
    }

    /** Дочитывает курсор под отдельным идентификатором отмены. */
    private RowBatch readBatch(SessionState session, ResultId id, Cursor cursor, int size) {
        if (size < 1) {
            throw error(ErrorCode.INVALID_INPUT, "Batch size must be positive");
        }
        if (cursor.complete) {
            return new RowBatch(List.of(), true);
        }

        OperationId readOperation = new OperationId(UUID.randomUUID());
        RowBatch batch = cursor.activity.run(session, readOperation,
            () -> session.ports().sql().fetchRows(session.session().id(), id, readOperation, size));
        cursor.complete = batch.complete();
        return batch;
    }

    /** Освобождает курсор у адаптера и удаляет его из реестра. */
    private void releaseResult(SessionState session, ResultId id, Cursor cursor) {
        cursor.closing = true;
        safelyRun(() -> session.ports().sql().closeResult(session.session().id(), id));
        shared.cursors.remove(id, cursor);
    }

    /** Создаёт сервисы с общим учётом идентификаторов и курсоров. */
    public static final class Factory {
        private final SessionRegistry sessions;
        private final Map<OperationId, SqlActivity> operations = new ConcurrentHashMap<>();
        private final Map<ResultId, SessionId> owners = new ConcurrentHashMap<>();
        private final Map<ResultId, Cursor> cursors = new ConcurrentHashMap<>();

        public Factory(SessionRegistry sessions) {
            this.sessions = Objects.requireNonNull(sessions);
            this.sessions.onSessionClosed(this::releaseSession);
        }

        /** Даёт вкладкам SQL-операции выбранного подключения. */
        public SqlService forSession(SessionId sessionId) {
            sessions.requireKnown(sessionId);
            return new SqlService(sessionId, this);
        }

        /** Удаляет курсоры после отключения базы. */
        private void releaseSession(SessionId sessionId) {
            cursors.values().removeIf(cursor -> cursor.owner.equals(sessionId));
        }
    }

    /** Действие после проверки запроса и возможностей адаптера. */
    @FunctionalInterface
    private interface Statement<T> {
        T run(SessionState state, SqlActivity activity, Capabilities capabilities);
    }

    /** Хранит состояние SQL и догрузки для отмены по одному идентификатору. */
    private static final class SqlActivity {
        /** Состояния операции от резервирования до завершения. */
        private enum Phase { RESERVED, PENDING, RUNNING, IDLE }

        private Phase phase = Phase.RESERVED;
        private final SessionId owner;
        private boolean cancellationRequested;
        private SqlExecutionPort port;
        private OperationId adapterOperation;

        private SqlActivity(SessionId owner) {
            this.owner = owner;
        }

        /** Закрепляет идентификатор за однократным запуском. */
        private synchronized void submit(SessionId session) {
            checkOwner(session);
            if (phase != Phase.RESERVED) {
                throw error(ErrorCode.CONFLICT, "Operation ID already used");
            }

            phase = Phase.PENDING;
        }

        /** Завершает попытку, остановленную до вызова адаптера. */
        private synchronized void endSubmission() {
            if (phase == Phase.PENDING) {
                phase = Phase.IDLE;
            }
        }

        /** Останавливает ещё не запущенную отменённую операцию. */
        private synchronized void checkPendingCancellation() {
            if (cancellationRequested) {
                throw error(ErrorCode.CANCELLED, "SQL operation cancelled before execution");
            }
        }

        /** Выполняет запрос или догрузку с возможностью отмены. */
        private <T> T run(SessionState session, OperationId operation, Supplier<T> action) {
            session.startWork(() -> begin(session.ports().sql(), operation),
                () -> cancel(session.session().id()));

            try {
                return action.get();
            } finally {
                finish();
                session.finishWork();
            }
        }

        /** Запоминает отмену или передаёт её активному адаптеру. */
        private synchronized CancelResult cancel(SessionId session) {
            checkOwner(session);
            switch (phase) {
                case RESERVED, PENDING -> {
                    cancellationRequested = true;
                    return CancelResult.REQUESTED;
                }
                case RUNNING -> {
                    if (cancellationRequested) {
                        return CancelResult.REQUESTED;
                    }

                    // Держим фазу неизменной, пока порт принимает запрос отмены.
                    CancelResult result = safely(() -> port.cancel(owner, adapterOperation));
                    cancellationRequested = result == CancelResult.REQUESTED;
                    return result;
                }
                default -> {
                    return CancelResult.NOT_ACTIVE;
                }
            }
        }

        /** Связывает текущую фазу с операцией адаптера. */
        private synchronized void begin(SqlExecutionPort activePort, OperationId operation) {
            checkPendingCancellation();
            port = activePort;
            adapterOperation = operation;
            phase = Phase.RUNNING;
        }

        /** Снимает активную фазу после завершения вызова. */
        private synchronized void finish() {
            port = null;
            adapterOperation = null;
            cancellationRequested = false;
            phase = Phase.IDLE;
        }

        /** Защищает операцию от вызовов из другой сессии. */
        private void checkOwner(SessionId session) {
            if (!owner.equals(session)) {
                throw error(ErrorCode.WRONG_SESSION, "Operation belongs to another session");
            }
        }
    }

    /** Хранит метаданные и состояние открытого курсора. */
    private static final class Cursor {
        final SessionId owner;
        final SqlActivity activity;
        final List<ResultColumn> columns;
        boolean complete;
        boolean transferred;
        boolean closing;

        Cursor(SessionId owner, SqlActivity activity, List<ResultColumn> columns,
            boolean complete) {
            this.owner = owner;
            this.activity = activity;
            this.columns = columns;
            this.complete = complete;
        }
    }

    /** Даёт экспорту исключительный доступ к оставшимся строкам. */
    private final class TransferredRows implements RowSource {
        private final SessionState session;
        private final ResultId id;
        private final Cursor cursor;
        private boolean closing;

        TransferredRows(SessionState session, ResultId id, Cursor cursor) {
            this.session = session;
            this.id = id;
            this.cursor = cursor;
        }

        /** Возвращает метаданные колонок курсора. */
        @Override
        public List<ResultColumn> columns() {
            return cursor.columns;
        }

        /** Обозначает источник оставшихся строк. */
        @Override
        public RowScope scope() {
            return RowScope.REMAINING;
        }

        /** Читает следующую порцию переданного курсора. */
        @Override
        public synchronized RowBatch fetch(int size) {
            if (closing) {
                throw error(ErrorCode.NOT_FOUND, "Source closed");
            }
            return session.work(state -> SqlService.this.readBatch(state, id, cursor, size));
        }

        /** Освобождает курсор с возможностью повторной очистки. */
        @Override
        public synchronized void close() {
            closing = true;
            session.cleanup(() -> {
                if (shared.cursors.get(id) == cursor) {
                    releaseResult(session, id, cursor);
                }
            });
        }
    }
}
