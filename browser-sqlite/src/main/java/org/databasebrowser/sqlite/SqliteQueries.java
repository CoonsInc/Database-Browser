package org.databasebrowser.sqlite;

import static org.databasebrowser.core.domain.error.Errors.error;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.databasebrowser.core.domain.id.OperationId;
import org.databasebrowser.core.domain.id.ResultId;
import org.databasebrowser.core.domain.id.SessionId;
import org.databasebrowser.core.domain.sql.CancelResult;
import org.databasebrowser.core.domain.sql.ExecutionMode;
import org.databasebrowser.core.domain.sql.SqlOptions;
import org.databasebrowser.core.domain.sql.SqlParameter;
import org.databasebrowser.core.domain.sql.SqlRequest;
import org.databasebrowser.core.domain.sql.TransactionPolicy;
import org.databasebrowser.core.domain.sql.result.ResultColumn;
import org.databasebrowser.core.domain.sql.result.Row;
import org.databasebrowser.core.domain.sql.result.RowBatch;
import org.databasebrowser.core.domain.sql.result.SqlExecution;
import org.databasebrowser.core.domain.sql.result.SqlStatus;
import org.databasebrowser.core.domain.sql.result.Statistics;
import org.databasebrowser.core.domain.sql.value.BinaryValue;
import org.databasebrowser.core.domain.sql.value.BooleanValue;
import org.databasebrowser.core.domain.sql.value.DateValue;
import org.databasebrowser.core.domain.sql.value.NullValue;
import org.databasebrowser.core.domain.sql.value.NumberValue;
import org.databasebrowser.core.domain.sql.value.OffsetTimestampValue;
import org.databasebrowser.core.domain.sql.value.SqlValue;
import org.databasebrowser.core.domain.sql.value.TextValue;
import org.databasebrowser.core.domain.sql.value.TimeValue;
import org.databasebrowser.core.domain.sql.value.TimestampValue;
import org.databasebrowser.core.port.SqlExecutionPort;
import org.sqlite.SQLiteConnection;
import org.sqlite.core.CoreStatement;

/** Выполняет SQL и хранит JDBC-курсоры одного подключения. */
final class SqliteQueries implements SqlExecutionPort {
    private final SqliteSession session;
    private final SqliteOperations operations = new SqliteOperations();
    private final Map<ResultId, Cursor> cursors = new HashMap<>();

    SqliteQueries(SqliteSession session) {
        this.session = session;
    }

    @Override
    public SqlExecution execute(SessionId id, SqlRequest request) {
        SQLiteConnection connection = session.connection(id);
        validateRequest(request);
        boolean writesRows = SqliteSql.validateSingleStatement(request.sql());

        ResultId resultId = new ResultId(UUID.randomUUID());
        try {
            return operations.run(connection, request.operationId(), request.options().timeout(),
                operation -> execute(connection, request, writesRows, resultId, operation));
        } catch (RuntimeException e) {
            closeAfterFailure(resultId, e);
            throw e;
        }
    }

    @Override
    public RowBatch fetchRows(SessionId id, ResultId resultId, int size) {
        return fetchRows(id, resultId, new OperationId(UUID.randomUUID()), size);
    }

    @Override
    public RowBatch fetchRows(SessionId id, ResultId resultId, OperationId operationId, int size) {
        SQLiteConnection connection = session.connection(id);
        if (size < 1 || operationId == null) {
            throw error(ErrorCode.INVALID_INPUT, "A positive batch size and operation ID are required");
        }
        Cursor cursor = cursors.get(resultId);
        if (cursor == null || cursor.failed) {
            throw error(ErrorCode.NOT_FOUND, "SQLite result is closed");
        }

        try {
            return operations.run(connection, operationId, cursor.timeout,
                operation -> cursor.read(size, operation));
        } catch (RuntimeException e) {
            cursor.failed = true;
            closeAfterFailure(resultId, e);
            throw e;
        }
    }

    @Override
    public CancelResult cancel(SessionId id, OperationId operationId) {
        session.checkOwner(id);
        return session.isOpen() ? operations.cancel(operationId) : CancelResult.NOT_ACTIVE;
    }

    @Override
    public void closeResult(SessionId id, ResultId resultId) {
        session.checkOwner(id);
        try {
            closeResult(resultId);
        } catch (SQLException e) {
            throw SqliteErrors.failure(e, ErrorCode.SQL);
        }
    }

    void closeResults() throws SQLException {
        SQLException failure = null;
        for (var iterator = cursors.values().iterator(); iterator.hasNext();) {
            try {
                iterator.next().close();
                iterator.remove();
            } catch (SQLException e) {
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
    }

    void clearClosedResults() {
        cursors.clear();
    }

    private SqlExecution execute(SQLiteConnection connection, SqlRequest request,
        boolean writesRows, ResultId resultId, SqliteOperations.Active operation) throws SQLException {
        long startedAt = System.nanoTime();
        PreparedStatement statement = connection.prepareStatement(request.sql());
        try {
            bindParameters(statement, request.parameters());
            operation.checkStopped();
            if (!statement.execute()) {
                OptionalLong affected = writesRows
                    ? OptionalLong.of(connection.getDatabase().changes()) : OptionalLong.empty();
                statement.close();
                return success(startedAt, Optional.empty(), List.of(),
                    new RowBatch(List.of(), true), affected);
            }

            ResultSet rows = statement.getResultSet();
            List<ResultColumn> columns = readColumns(statement, rows.getMetaData());
            Cursor cursor = new Cursor(statement, rows, columns.size(), request.options().timeout());
            RowBatch first = cursor.read(request.options().initialBatchSize(), operation);
            cursors.put(resultId, cursor);
            return success(startedAt, Optional.of(resultId), columns, first, OptionalLong.empty());
        } catch (SQLException | RuntimeException e) {
            try {
                statement.close();
            } catch (SQLException cleanup) {
                e.addSuppressed(SqliteErrors.failure(cleanup, ErrorCode.SQL));
            }
            throw e;
        }
    }

    private void closeAfterFailure(ResultId resultId, RuntimeException failure) {
        try {
            closeResult(resultId);
        } catch (SQLException e) {
            failure.addSuppressed(SqliteErrors.failure(e, ErrorCode.SQL));
        }
    }

    private void closeResult(ResultId resultId) throws SQLException {
        Cursor cursor = cursors.get(resultId);
        if (cursor != null) {
            cursor.close();
            cursors.remove(resultId);
        }
    }

    private static void validateRequest(SqlRequest request) {
        if (request == null || request.operationId() == null || request.options() == null) {
            throw error(ErrorCode.INVALID_INPUT, "SQLite request, operation ID and options are required");
        }
        SqlOptions options = request.options();
        if (options.mode() != ExecutionMode.SINGLE_STATEMENT
            || options.transaction() != TransactionPolicy.AUTOCOMMIT) {
            throw error(ErrorCode.UNSUPPORTED, "SQLite supports single statements in autocommit mode");
        }
        if (options.initialBatchSize() < 1 || options.timeout() == null
            || options.timeout().isNegative()) {
            throw error(ErrorCode.INVALID_INPUT, "Invalid SQLite batch size or timeout");
        }
    }

    /** Проверяет позиции и привязывает значения к подготовленной команде. */
    private static void bindParameters(PreparedStatement statement, List<SqlParameter> parameters)
        throws SQLException {
        int count = statement.getParameterMetaData().getParameterCount();
        if (count != parameters.size()) {
            throw error(ErrorCode.INVALID_INPUT, "SQL parameter count does not match the request");
        }

        boolean[] bound = new boolean[count];
        for (SqlParameter parameter : parameters) {
            int position = parameter.position();
            if (position < 1 || position > count || bound[position - 1]) {
                throw error(ErrorCode.INVALID_INPUT, "SQL parameter position is invalid or duplicated");
            }
            bindValue(statement, position, parameter.value());
            bound[position - 1] = true;
        }
    }

    private static void bindValue(PreparedStatement statement, int position, SqlValue value)
        throws SQLException {
        if (value instanceof NullValue) {
            statement.setNull(position, Types.NULL);
        } else if (value instanceof TextValue text) {
            statement.setString(position, text.value());
        } else if (value instanceof BinaryValue binary) {
            statement.setBytes(position, binary.value());
        } else if (value instanceof NumberValue number) {
            bindNumber(statement, position, number.value());
        } else if (value instanceof BooleanValue bool) {
            statement.setBoolean(position, bool.value());
        } else if (value instanceof DateValue date) {
            statement.setString(position, date.value().toString());
        } else if (value instanceof TimeValue time) {
            statement.setString(position, time.value().toString());
        } else if (value instanceof TimestampValue timestamp) {
            statement.setString(position, timestamp.value().toString());
        } else if (value instanceof OffsetTimestampValue timestamp) {
            statement.setString(position, timestamp.value().toString());
        }
    }

    private static void bindNumber(PreparedStatement statement, int position, BigDecimal value)
        throws SQLException {
        try {
            statement.setLong(position, value.longValueExact());
        } catch (ArithmeticException e) {
            double real = value.doubleValue();
            if (!Double.isFinite(real) || real == 0 && value.signum() != 0) {
                throw error(ErrorCode.INVALID_INPUT, "Number is outside the SQLite numeric range");
            }
            statement.setDouble(position, real);
        }
    }

    /** Получает объявленный тип, если колонка результата пришла из таблицы. */
    private static List<ResultColumn> readColumns(PreparedStatement statement,
        ResultSetMetaData metadata) throws SQLException {
        var pointer = ((CoreStatement) statement).pointer;
        int count = metadata.getColumnCount();
        List<ResultColumn> columns = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            int index = i - 1;
            String type = pointer.safeRun((db, ptr) -> db.column_decltype(ptr, index));
            columns.add(new ResultColumn(metadata.getColumnLabel(i),
                Optional.ofNullable(type).filter(name -> !name.isBlank()), Optional.empty()));
        }
        return columns;
    }

    private static SqlValue readValue(Object value) {
        if (value == null) {
            return new NullValue();
        }
        if (value instanceof byte[] binary) {
            return new BinaryValue(binary);
        }
        if (value instanceof Integer || value instanceof Long) {
            return new NumberValue(BigDecimal.valueOf(((Number) value).longValue()));
        }
        if (value instanceof Double real && Double.isFinite(real)) {
            return new NumberValue(BigDecimal.valueOf(real));
        }
        if (value instanceof String text) {
            return new TextValue(text);
        }
        throw error(ErrorCode.UNSUPPORTED, "SQLite returned a value outside the supported types");
    }

    private static SqlExecution success(long startedAt, Optional<ResultId> resultId,
        List<ResultColumn> columns, RowBatch first, OptionalLong affected) {
        long received = first.rows().size();
        OptionalLong total = resultId.isPresent() && first.complete()
            ? OptionalLong.of(received) : OptionalLong.empty();
        var statistics =
            new Statistics(Duration.ofNanos(System.nanoTime() - startedAt), received, affected, total);
        return new SqlExecution(SqlStatus.SUCCEEDED, resultId, columns, first, statistics, List.of());
    }

    /** Держит одну строку вперёд, чтобы точно определить конец результата. */
    private static final class Cursor {
        private final PreparedStatement statement;
        private final ResultSet rows;
        private final int width;
        private final Duration timeout;
        private boolean started;
        private boolean hasRow;
        private boolean closed;
        private boolean failed;

        private Cursor(PreparedStatement statement, ResultSet rows, int width, Duration timeout) {
            this.statement = statement;
            this.rows = rows;
            this.width = width;
            this.timeout = timeout;
        }

        private RowBatch read(int size, SqliteOperations.Active operation) throws SQLException {
            if (closed) {
                return new RowBatch(List.of(), true);
            }
            List<Row> batch = new ArrayList<>();
            if (!started) {
                advance(operation);
                started = true;
            }
            while (hasRow && batch.size() < size) {
                List<SqlValue> values = new ArrayList<>(width);
                for (int i = 1; i <= width; i++) {
                    values.add(readValue(rows.getObject(i)));
                }
                batch.add(new Row(values));
                advance(operation);
            }
            if (!hasRow) {
                close();
            }
            return new RowBatch(batch, !hasRow);
        }

        private void advance(SqliteOperations.Active operation) throws SQLException {
            operation.checkStopped();
            hasRow = rows.next();
            operation.checkStopped();
        }

        private void close() throws SQLException {
            if (!closed) {
                statement.close();
                closed = true;
            }
        }
    }
}
