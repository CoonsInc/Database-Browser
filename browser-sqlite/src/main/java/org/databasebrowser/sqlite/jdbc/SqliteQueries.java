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
import java.util.OptionalLong;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.databasebrowser.core.domain.sql.PlanNode;
import org.databasebrowser.core.domain.sql.PlanNodeType;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.databasebrowser.core.port.QueryPlanReader;
import org.databasebrowser.core.port.SqlExecutor;
import org.databasebrowser.sqlite.sql.SqliteSql;
import org.jspecify.annotations.Nullable;
import org.sqlite.SQLiteConnection;

public final class SqliteQueries implements SqlExecutor, QueryPlanReader {
    private static final Pattern ACCESS = Pattern.compile(
        "^(SCAN|SEARCH) (\\S+?)(?: USING (?:(?:COVERING )?INDEX (\\S+)|INTEGER PRIMARY KEY))?(?: \\((.*)\\))?$");

    private final SQLiteConnection connection;

    public SqliteQueries(SQLiteConnection connection) {
        this.connection = connection;
    }

    @Override
    public SqlCursor query(String sql, Duration timeout, boolean atomic, BooleanSupplier cancelled,
        @Nullable Object... parameters) {
        if (atomic) {
            throw new CoreException(ErrorCode.UNSUPPORTED, "Адаптер SQLite выполняет SQL в режиме autocommit");
        }
        boolean writesRows = SqliteSql.validateSingleStatement(sql);
        var progress = new SqliteProgress(connection, timeout, cancelled);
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

    @Override
    public List<PlanNode> explain(String sql, Duration timeout, boolean analyze, BooleanSupplier cancelled,
        @Nullable Object... parameters) {
        if (analyze) {
            throw new CoreException(ErrorCode.UNSUPPORTED, "SQLite не поддерживает EXPLAIN ANALYZE");
        }
        String explain = SqliteSql.estimatedPlanSql(sql);
        var progress = new SqliteProgress(connection, timeout, cancelled);
        Map<Integer, PlanNode> nodes = new LinkedHashMap<>();
        Map<Integer, Integer> parents = new HashMap<>();

        try (progress; var statement = connection.prepareStatement(explain)) {
            bind(statement, parameters);
            progress.checkStopped();
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    progress.checkStopped();
                    int id = rows.getInt(1);
                    parents.put(id, rows.getInt(2));
                    nodes.put(id, node(rows.getString(4)));
                }
            }
            progress.checkStopped();
        } catch (SQLException e) {
            throw progress.failure(e);
        }

        Map<Integer, List<Integer>> children = new HashMap<>();
        List<Integer> roots = new ArrayList<>();
        for (int id : nodes.keySet()) {
            int parent = parents.get(id);
            if (parent == 0 || parent == id || !nodes.containsKey(parent)) {
                roots.add(id);
            } else {
                children.computeIfAbsent(parent, key -> new ArrayList<>()).add(id);
            }
        }
        return roots.stream().map(id -> tree(id, nodes, children)).toList();
    }

    private static PlanNode tree(int id, Map<Integer, PlanNode> nodes, Map<Integer, List<Integer>> children) {
        PlanNode node = nodes.get(id);
        var descendants = children.getOrDefault(id, List.of()).stream()
            .map(child -> tree(child, nodes, children)).toList();
        return new PlanNode(node.type(), node.table(), node.index(), node.condition(), node.note(),
            node.raw(), descendants);
    }

    private static PlanNode node(String detail) {
        var access = ACCESS.matcher(detail);
        boolean matched = access.matches();
        return new PlanNode(planType(detail), matched ? access.group(2) : null,
            matched ? access.group(3) : null, matched ? access.group(4) : null, null, detail, List.of());
    }

    private static PlanNodeType planType(String detail) {
        if (detail.startsWith("SEARCH ")) {
            return PlanNodeType.SEARCH;
        }
        if (detail.startsWith("SCAN ")) {
            return detail.contains("INDEX ") ? PlanNodeType.INDEX_SCAN : PlanNodeType.SCAN;
        }
        if (detail.startsWith("USE TEMP B-TREE FOR ORDER BY")) {
            return PlanNodeType.SORT;
        }
        if (detail.startsWith("USE TEMP B-TREE FOR GROUP BY")) {
            return PlanNodeType.AGGREGATE;
        }
        return PlanNodeType.UNKNOWN;
    }

    private static void bind(PreparedStatement statement, @Nullable Object[] parameters) throws SQLException {
        if (statement.getParameterMetaData().getParameterCount() != parameters.length) {
            throw new CoreException(ErrorCode.INVALID_INPUT, "Количество параметров SQL не совпадает");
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
                throw new CoreException(ErrorCode.INVALID_INPUT, "Неподдерживаемый тип параметра SQL");
            }
        }
    }

    private static void bindNumber(PreparedStatement statement, int position, BigDecimal value) throws SQLException {
        try {
            statement.setLong(position, value.longValueExact());
        } catch (ArithmeticException e) {
            double number = value.doubleValue();
            if (!Double.isFinite(number) || number == 0 && value.signum() != 0) {
                throw new CoreException(ErrorCode.INVALID_INPUT, "Число вне диапазона SQLite");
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
            failure.addSuppressed(SqliteErrors.failure(e, ErrorCode.SQL));
        }
    }
}
