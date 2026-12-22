package org.databasebrowser.sqlite.jdbc;

import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SequencedMap;
import java.util.regex.Pattern;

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
import org.databasebrowser.core.port.QueryPlanReader;
import org.databasebrowser.sqlite.domain.plan.SqliteAutomaticIndexAccess;
import org.databasebrowser.sqlite.domain.plan.SqlitePlanMethod;
import org.databasebrowser.sqlite.sql.SqliteStatements;

import org.jspecify.annotations.Nullable;
import org.sqlite.SQLiteConnection;

public final class SqliteQueryPlanReader implements QueryPlanReader {

    record PlanRow(int parent, String detail) {}

    private static final Pattern SCAN = Pattern.compile("^SCAN (?<source>\\S+)$");

    private static final Pattern INDEX_ACCESS = Pattern.compile(
        "^(?<operation>SCAN|SEARCH) (?<source>\\S+) USING (?:"
            + "(?<covering>COVERING )?INDEX (?<index>[^\\s()]+)"
            + "|(?<automatic>AUTOMATIC(?: PARTIAL)? COVERING INDEX)"
            + ")(?: \\((?<condition>.+)\\))?$");

    private static final Pattern PRIMARY_KEY_LOOKUP = Pattern.compile(
        "^SEARCH (?<source>\\S+) USING INTEGER PRIMARY KEY \\((?<condition>.+)\\)$");

    private final SQLiteConnection connection;

    public SqliteQueryPlanReader(SQLiteConnection connection) {
        this.connection = connection;
    }

    @Override
    public List<PlanNode> explain(
        String sql,
        Duration timeout,
        boolean analyze,
        @Nullable Object... parameters
    ) {
        synchronized (connection) {
            if (analyze) {
                throw new UnsupportedFeatureException("SQLite не поддерживает EXPLAIN ANALYZE");
            }

            String explain = new SqliteStatements(sql).estimatedPlanSql();
            var progress = new SqliteProgress(connection, timeout);
            var rowsById = new LinkedHashMap<Integer, PlanRow>();

            try (progress; var statement = connection.prepareStatement(explain)) {
                SqliteParameterBinder.bind(statement, parameters);
                progress.checkStopped();

                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        progress.checkStopped();
                        int id = rows.getInt("id");
                        var row = new PlanRow(rows.getInt("parent"), rows.getString("detail"));
                        rowsById.put(id, row);
                    }
                }

                progress.checkStopped();
            } catch (SQLException e) {
                throw progress.failure(e);
            }

            return parse(rowsById);
        }
    }

    static List<PlanNode> parse(SequencedMap<Integer, PlanRow> rowsById) {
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
}
