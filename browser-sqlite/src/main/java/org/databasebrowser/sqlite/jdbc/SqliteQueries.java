package org.databasebrowser.sqlite.jdbc;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.regex.Pattern;
import org.databasebrowser.core.domain.error.ChangeOutcomeUnknownException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.core.domain.plan.GroupNode;
import org.databasebrowser.core.domain.plan.PlanNode;
import org.databasebrowser.core.domain.plan.ScanNode;
import org.databasebrowser.core.domain.plan.SearchNode;
import org.databasebrowser.core.domain.plan.SortNode;
import org.databasebrowser.core.domain.plan.UnknownNode;
import org.databasebrowser.core.domain.plan.detail.AccessPath;
import org.databasebrowser.core.domain.plan.detail.DirectAccess;
import org.databasebrowser.core.domain.plan.detail.IndexAccess;
import org.databasebrowser.core.domain.plan.detail.PrimaryKeyAccess;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.databasebrowser.core.port.QueryPlanReader;
import org.databasebrowser.core.port.SqlExecutor;
import org.databasebrowser.sqlite.domain.plan.detail.SqliteAutomaticIndexAccess;
import org.databasebrowser.sqlite.domain.plan.detail.SqlitePlanMethod;
import org.databasebrowser.sqlite.sql.SqliteSql;
import org.jspecify.annotations.Nullable;
import org.sqlite.SQLiteConnection;
import org.sqlite.SQLiteErrorCode;

public final class SqliteQueries implements SqlExecutor, QueryPlanReader {
    private static final Pattern SCAN = Pattern.compile("^SCAN (?<source>\\S+)$");
    private static final Pattern INDEX_ACCESS = Pattern.compile(
        "^(?<operation>SCAN|SEARCH) (?<source>\\S+) USING (?:"
            + "(?<covering>COVERING )?INDEX (?<index>[^\\s()]+)"
            + "|(?<automatic>AUTOMATIC(?: PARTIAL)? COVERING INDEX)"
            + ")(?: \\((?<condition>.+)\\))?$");
    private static final Pattern PRIMARY_KEY_LOOKUP = Pattern.compile(
        "^SEARCH (?<source>\\S+) USING INTEGER PRIMARY KEY \\((?<condition>.+)\\)$");

    private final SQLiteConnection connection;

    public SqliteQueries(SQLiteConnection connection) {
        this.connection = connection;
    }

    @Override
    public SqlCursor query(String sql, Duration timeout,
        @Nullable Object... parameters) {
        synchronized (connection) {
            var statements = SqliteSql.splitStatements(sql);
            if (statements.size() > 1) {
                if (parameters.length != 0) {
                    throw new UnsupportedFeatureException("Параметры поддерживаются для одной команды SQL");
                }
                return executeScript(statements, timeout);
            }
            boolean writesRows = SqliteSql.validateSingleStatement(sql);
            var progress = new SqliteProgress(connection, timeout, !SqliteSql.isBusyTimeoutPragma(sql));
            PreparedStatement statement = null;

            try (progress) {
                statement = connection.prepareStatement(sql);
                bind(statement, parameters);
                progress.checkStopped();
                if (!statement.execute()) {
                    var affected = writesRows ? OptionalLong.of(connection.getDatabase().changes()) : OptionalLong.empty();
                    statement.close();
                    return new SqliteCursor(connection, timeout, null, null, List.of(), affected);
                }

                var rows = statement.getResultSet();
                var metadata = rows.getMetaData();
                List<String> columns = new ArrayList<>();
                for (int i = 1; i <= metadata.getColumnCount(); i++) {
                    columns.add(metadata.getColumnLabel(i));
                }
                return new SqliteCursor(connection, timeout, statement, rows, columns, OptionalLong.empty());
            } catch (SQLException e) {
                closeAfterFailure(statement, e);
                throw progress.failure(e);
            } catch (RuntimeException e) {
                closeAfterFailure(statement, e);
                throw e;
            }
        }
    }

    private SqlCursor executeScript(List<String> statements, Duration timeout) {
        var writes = statements.stream().map(SqliteSql::validateScriptStatement).toList();
        var db = connection.getDatabase();
        var progress = new SqliteProgress(connection, timeout);
        long affected = 0;
        boolean transaction = false;
        try (progress) {
            db.exec("BEGIN", false);
            transaction = true;
            for (int i = 0; i < statements.size(); i++) {
                progress.checkStopped();
                try (var statement = connection.prepareStatement(statements.get(i))) {
                    if (statement.execute()) {
                        try (var rows = statement.getResultSet()) {
                            while (rows.next()) {
                                progress.checkStopped();
                            }
                        }
                    }
                    if (writes.get(i)) {
                        affected += db.changes();
                    }
                }
            }
            progress.checkStopped();
            db.exec("COMMIT", false);
            transaction = false;
        } catch (SQLException | RuntimeException error) {
            if (transaction) {
                try {
                    db.exec("ROLLBACK", false);
                } catch (SQLException cleanup) {
                    // SQLite может сама откатить транзакцию, например при INSERT OR ROLLBACK.
                    if (cleanup.getErrorCode() != SQLiteErrorCode.SQLITE_ERROR.code
                        || !cleanup.getMessage().contains("cannot rollback - no transaction is active")) {
                        var failure = new ChangeOutcomeUnknownException("Не удалось подтвердить откат SQL-скрипта");
                        failure.addSuppressed(error);
                        failure.addSuppressed(SqliteErrors.sqlFailure(cleanup));
                        throw failure;
                    }
                }
            }
            if (error instanceof SQLException sqlError) {
                throw progress.failure(sqlError);
            }
            throw (RuntimeException) error;
        }
        return new SqliteCursor(connection, timeout, null, null, List.of(),
            writes.contains(true) ? OptionalLong.of(affected) : OptionalLong.empty());
    }

    @Override
    public List<PlanNode> explain(String sql, Duration timeout, boolean analyze,
        @Nullable Object... parameters) {
        synchronized (connection) {
            if (analyze) {
                throw new UnsupportedFeatureException("SQLite не поддерживает EXPLAIN ANALYZE");
            }
            String explain = SqliteSql.estimatedPlanSql(sql);
            var progress = new SqliteProgress(connection, timeout);
            Map<Integer, PlanRow> rowsById = new LinkedHashMap<>();

            try (progress; var statement = connection.prepareStatement(explain)) {
                bind(statement, parameters);
                progress.checkStopped();
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        progress.checkStopped();
                        rowsById.put(rows.getInt(1), new PlanRow(rows.getInt(2), rows.getString(4)));
                    }
                }
                progress.checkStopped();
            } catch (SQLException e) {
                throw progress.failure(e);
            }

            Map<Integer, List<Integer>> children = new HashMap<>();
            List<Integer> roots = new ArrayList<>();
            for (var entry : rowsById.entrySet()) {
                int id = entry.getKey();
                int parent = entry.getValue().parent();
                if (parent == 0 || parent == id || !rowsById.containsKey(parent)) {
                    roots.add(id);
                } else {
                    children.computeIfAbsent(parent, key -> new ArrayList<>()).add(id);
                }
            }
            return roots.stream().map(id -> tree(id, rowsById, children)).toList();
        }
    }

    private record PlanRow(int parent, String detail) {}

    private static PlanNode tree(int id, Map<Integer, PlanRow> rowsById, Map<Integer, List<Integer>> children) {
        var descendants = children.getOrDefault(id, List.of()).stream()
            .map(child -> tree(child, rowsById, children)).toList();
        return node(rowsById.get(id).detail(), descendants);
    }

    private static PlanNode node(String detail, List<PlanNode> children) {
        var index = INDEX_ACCESS.matcher(detail);
        if (index.matches()) {
            String source = index.group("source");
            String condition = index.group("condition");
            AccessPath path = index.group("automatic") != null
                ? new SqliteAutomaticIndexAccess(true)
                : new IndexAccess(index.group("index"), index.group("covering") != null);
            if ("SCAN".equals(index.group("operation")) && condition == null) {
                return new ScanNode(source, path, detail, children);
            }
            if ("SEARCH".equals(index.group("operation")) && condition != null) {
                return new SearchNode(source, path, condition, detail, children);
            }
            return new UnknownNode(detail, children);
        }

        var lookup = PRIMARY_KEY_LOOKUP.matcher(detail);
        if (lookup.matches()) {
            return new SearchNode(lookup.group("source"), new PrimaryKeyAccess(),
                lookup.group("condition"), detail, children);
        }

        var scan = SCAN.matcher(detail);
        if (scan.matches()) {
            return new ScanNode(scan.group("source"), new DirectAccess(), detail, children);
        }

        return switch (detail) {
            case "USE TEMP B-TREE FOR ORDER BY", "USE TEMP B-TREE FOR RIGHT PART OF ORDER BY",
                "USE TEMP B-TREE FOR LAST TERM OF ORDER BY" ->
                new SortNode(Optional.of(SqlitePlanMethod.TEMPORARY_BTREE), detail, children);
            case "USE TEMP B-TREE FOR GROUP BY" ->
                new GroupNode(Optional.of(SqlitePlanMethod.TEMPORARY_BTREE), detail, children);
            default -> new UnknownNode(detail, children);
        };
    }

    private static void bind(PreparedStatement statement, @Nullable Object[] parameters) throws SQLException {
        if (statement.getParameterMetaData().getParameterCount() != parameters.length) {
            throw new InvalidInputException("Количество параметров SQL не совпадает");
        }
        for (int i = 0; i < parameters.length; i++) {
            Object value = parameters[i];
            int position = i + 1;
            if (value instanceof BigDecimal decimal) {
                bindNumber(statement, position, decimal);
            } else if (value instanceof BigInteger integer) {
                bindNumber(statement, position, new BigDecimal(integer));
            } else if (value instanceof TemporalAccessor temporal) {
                statement.setString(position, temporal.toString());
            } else if (value == null || value instanceof String || value instanceof byte[]
                || value instanceof Boolean || value instanceof Byte || value instanceof Short
                || value instanceof Integer || value instanceof Long
                || value instanceof Double real && Double.isFinite(real)
                || value instanceof Float single && Float.isFinite(single)) {
                statement.setObject(position, value);
            } else {
                throw new InvalidInputException("Неподдерживаемый тип параметра SQL");
            }
        }
    }

    private static void bindNumber(PreparedStatement statement, int position, BigDecimal value) throws SQLException {
        try {
            statement.setLong(position, value.longValueExact());
        } catch (ArithmeticException e) {
            double number = value.doubleValue();
            if (!Double.isFinite(number) || number == 0 && value.signum() != 0) {
                throw new InvalidInputException("Число вне диапазона SQLite");
            }
            statement.setDouble(position, number);
        }
    }

    private static void closeAfterFailure(PreparedStatement statement, Exception failure) {
        if (statement == null) {
            return;
        }
        try {
            statement.close();
        } catch (SQLException e) {
            failure.addSuppressed(SqliteErrors.sqlFailure(e));
        }
    }
}
