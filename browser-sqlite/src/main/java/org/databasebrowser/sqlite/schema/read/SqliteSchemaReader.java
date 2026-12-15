package org.databasebrowser.sqlite.schema.read;

import static org.databasebrowser.sqlite.sql.SqliteSql.quoteIdentifier;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Index;
import org.databasebrowser.core.domain.Schema;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.Trigger;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.columns.ColumnValue;
import org.databasebrowser.core.domain.columns.DefaultValue;
import org.databasebrowser.core.domain.columns.GeneratedValue;
import org.databasebrowser.core.domain.constraints.ColumnConstraintKind;
import org.databasebrowser.core.domain.schema.ObjectKind;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;
import org.databasebrowser.core.port.SchemaReader;
import org.databasebrowser.sqlite.domain.SqliteConstraintKind;
import org.databasebrowser.sqlite.jdbc.SqliteErrors;
import org.databasebrowser.sqlite.sql.SqliteSql;
import org.jspecify.annotations.Nullable;
import org.sqlite.SQLiteConnection;
import org.sqlite.SQLiteErrorCode;

public final class SqliteSchemaReader implements SchemaReader {
    private static final String SAVEPOINT = "dbbrowser_schema_read";

    private final SQLiteConnection connection;

    public SqliteSchemaReader(SQLiteConnection connection) {
        this.connection = connection;
    }

    @Override
    public Database read() {
        try (var transaction = connection.createStatement()) {
            transaction.execute("SAVEPOINT " + SAVEPOINT);
            try {
                Database database = readTree();
                transaction.execute("RELEASE " + SAVEPOINT);
                return database;
            } catch (SQLException | RuntimeException e) {
                try {
                    transaction.execute("ROLLBACK TO " + SAVEPOINT);
                    transaction.execute("RELEASE " + SAVEPOINT);
                } catch (SQLException cleanup) {
                    e.addSuppressed(SqliteErrors.sqlFailure(cleanup));
                }
                throw e;
            }
        } catch (SQLException e) {
            throw SqliteErrors.sqlFailure(e);
        }
    }

    @Override
    public Object getSchemaVersion() {
        return versions(false);
    }

    @Override
    public Object getDatabaseVersion() {
        return versions(true);
    }

    private Object versions(boolean includeData) {
        try {
            List<Object> versions = new ArrayList<>();
            // Пустая temp может впервые появиться при компиляции RENAME.
            long temporarySchemaVersion = 0;
            try (var statement = connection.createStatement(); var rows = statement.executeQuery("PRAGMA database_list")) {
                while (rows.next()) {
                    String namespace = rows.getString("name");
                    if (sameIdentifier(namespace, "temp")) {
                        temporarySchemaVersion = pragma("temp.schema_version");
                    } else {
                        versions.add(namespace);
                        versions.add(Objects.toString(rows.getString("file"), ""));
                        versions.add(pragma(quoteIdentifier(namespace) + ".schema_version"));
                        if (includeData) {
                            versions.add(pragma(quoteIdentifier(namespace) + ".data_version"));
                        }
                    }
                }
            }
            versions.add(temporarySchemaVersion);
            if (includeData) {
                versions.add(connection.getDatabase().total_changes());
            }
            return List.copyOf(versions);
        } catch (SQLException e) {
            throw SqliteErrors.sqlFailure(e);
        }
    }

    public long pragma(String name) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("PRAGMA " + name)) {
            if (!rows.next()) {
                throw new SQLException("Missing PRAGMA value");
            }
            return rows.getLong(1);
        }
    }

    @Override
    public String defaultSchema() {
        return "main";
    }

    @Override
    public boolean sameIdentifier(String left, String right) {
        return SqliteSql.sameIdentifier(left, right);
    }

    private List<SchemaObjectRef> findSqlReferences(SchemaObjectRef object, String sourceSql, List<SchemaObjectRef> candidates) {
        String body = SqliteSql.afterKeyword(sourceSql, object.kind() == ObjectKind.VIEW ? "AS" : "BEGIN").orElse("");
        var tokens = SqliteSql.tokens(body);
        var found = new LinkedHashSet<SchemaObjectRef>();
        for (int i = 1; i < tokens.size(); i++) {
            var previous = tokens.get(i - 1);
            if (!previous.is("FROM") && !previous.is("JOIN") && !previous.is("INTO") && !previous.is("UPDATE")) {
                continue;
            }

            var token = tokens.get(i);
            String name = SqliteSql.identifier(body, token);
            String namespace = object.schema();
            boolean qualified = SqliteSql.is(tokens, i + 1, ".");
            if (qualified && i + 2 < tokens.size()) {
                namespace = name;
                name = SqliteSql.identifier(body, tokens.get(i + 2));
            }
            if (name != null && namespace != null) {
                var relation = resolveRelation(candidates, namespace, name);
                if (relation.isEmpty() && !qualified && sameIdentifier(namespace, "temp")) {
                    relation = resolveRelation(candidates, "main", name);
                }
                relation.ifPresent(found::add);
            }
        }
        return List.copyOf(found);
    }

    public boolean hasViewTriggers(String namespace, String name) {
        try {
            if (hasLocalTriggers(namespace, name)) {
                return true;
            }
            if (sameIdentifier(namespace, "temp")) {
                return false;
            }
            try (var statement = connection.prepareStatement("""
                SELECT sql FROM temp.sqlite_schema
                WHERE type = 'trigger' AND tbl_name = ? COLLATE NOCASE
                """)) {
                statement.setString(1, name);
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        var owner = new SqliteSchemaSql(rows.getString(1)).triggerOwnerNamespace();
                        if (owner == null || sameIdentifier(owner, namespace)) {
                            return true;
                        }
                    }
                }
            }
            return false;
        } catch (SQLException e) {
            throw SqliteErrors.sqlFailure(e);
        }
    }

    private boolean hasLocalTriggers(String namespace, String name) throws SQLException {
        try (var statement = connection.prepareStatement("""
            SELECT 1 FROM %s.sqlite_schema
            WHERE type = 'trigger' AND tbl_name = ? COLLATE NOCASE LIMIT 1
            """.formatted(quoteIdentifier(namespace)))) {
            statement.setString(1, name);
            try (var rows = statement.executeQuery()) {
                return rows.next();
            }
        }
    }

    private java.util.Optional<SchemaObjectRef> resolveRelation(List<SchemaObjectRef> objects, String schema, String name) {
        return objects.stream().filter(candidate -> (candidate.kind() == ObjectKind.TABLE || candidate.kind() == ObjectKind.VIEW)
            && sameIdentifier(candidate.schema(), schema) && sameIdentifier(candidate.name(), name)).findFirst();
    }

    private Database readTree() throws SQLException {
        List<String> namespaces = namespaces();
        List<SqliteDefinition> entries = new ArrayList<>();
        for (String namespace : namespaces) {
            entries.addAll(definitions(namespace));
        }

        List<SqliteDefinition> relations = entries.stream().filter(SqliteDefinition::relation).toList();
        Map<SqliteDefinition, List<Trigger>> triggers = new HashMap<>();
        Map<String, List<Trigger>> unattached = new HashMap<>();
        for (var entry : entries) {
            if (entry.kind().equals("trigger") && entry.sql() != null) {
                var source = new SqliteSchemaSql(entry.sql());
                var owner = triggerOwner(entry, source.triggerOwnerNamespace(), relations);
                Trigger trigger = source.trigger(entry);
                if (owner == null) {
                    unattached.computeIfAbsent(entry.namespace(), key -> new ArrayList<>()).add(trigger);
                } else {
                    triggers.computeIfAbsent(owner, key -> new ArrayList<>()).add(trigger);
                }
            }
        }

        Map<String, List<SqliteDefinition>> indexes = new HashMap<>();
        for (var entry : entries) {
            if (entry.kind().equals("index")) {
                indexes.computeIfAbsent(entry.namespace(), key -> new ArrayList<>()).add(entry);
            }
        }
        List<Schema> schemas = new ArrayList<>();
        for (String namespace : namespaces) {
            List<Table> tables = new ArrayList<>();
            List<View> views = new ArrayList<>();
            for (var relation : relations) {
                if (!relation.namespace().equals(namespace)) {
                    continue;
                }
                var children = triggers.getOrDefault(relation, List.of());
                if (relation.kind().equals("table")) {
                    tables.add(readTable(relation, children, indexes.getOrDefault(namespace, List.of())));
                } else {
                    views.add(readView(relation, children));
                }
            }
            schemas.add(new Schema(namespace, tables, views, unattached.getOrDefault(namespace, List.of())));
        }
        return new Database(schemas, readSqlReferences(entries, relations));
    }

    private Map<SchemaObjectRef, List<SchemaObjectRef>> readSqlReferences(List<SqliteDefinition> entries,
        List<SqliteDefinition> relations) {
        var candidates = relations.stream().map(relation -> new SchemaObjectRef(relation.namespace(),
            relation.kind().equals("table") ? ObjectKind.TABLE : ObjectKind.VIEW, relation.name())).toList();
        var references = new HashMap<SchemaObjectRef, List<SchemaObjectRef>>();
        for (var entry : entries) {
            String sql = entry.sql();
            if (sql == null || (!entry.kind().equals("view") && !entry.kind().equals("trigger"))) {
                continue;
            }
            var kind = entry.kind().equals("view") ? ObjectKind.VIEW : ObjectKind.TRIGGER;
            var object = new SchemaObjectRef(entry.namespace(), kind, entry.name());
            var targets = findSqlReferences(object, sql, candidates);
            if (!targets.isEmpty()) {
                references.put(object, targets);
            }
        }
        return references;
    }

    private static @Nullable SqliteDefinition triggerOwner(SqliteDefinition trigger,
        @Nullable String explicitNamespace, List<SqliteDefinition> relations) {
        String namespace = explicitNamespace == null ? trigger.namespace() : explicitNamespace;
        SqliteDefinition fallback = null;
        boolean ambiguous = false;
        for (var relation : relations) {
            if (!SqliteSql.sameIdentifier(relation.name(), trigger.owner())) {
                continue;
            }
            if (SqliteSql.sameIdentifier(relation.namespace(), namespace)) {
                return relation;
            }
            if (explicitNamespace == null && trigger.namespace().equals("temp")) {
                ambiguous |= fallback != null;
                fallback = relation;
            }
        }
        return ambiguous ? null : fallback;
    }

    private List<String> namespaces() throws SQLException {
        List<String> result = new ArrayList<>();
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("PRAGMA database_list")) {
            while (rows.next()) {
                result.add(rows.getString("name"));
            }
        }
        return result;
    }

    private List<SqliteDefinition> definitions(String namespace) throws SQLException {
        String sql = """
            SELECT type, name, tbl_name, sql
            FROM %s.sqlite_schema AS entry
            WHERE (substr(name, 1, 7) <> 'sqlite_' OR (type = 'index' AND sql IS NULL))
              AND NOT EXISTS (SELECT 1 FROM pragma_table_list
                WHERE "schema" = ? AND type = 'shadow' AND name = entry.tbl_name)
            ORDER BY type, name
            """.formatted(quoteIdentifier(namespace));
        List<SqliteDefinition> result = new ArrayList<>();
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, namespace);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    result.add(new SqliteDefinition(namespace, rows.getString("type"), rows.getString("name"),
                        rows.getString("tbl_name"), rows.getString("sql")));
                }
            }
        }
        return result;
    }

    private Table readTable(SqliteDefinition table, List<Trigger> triggers, List<SqliteDefinition> definitions)
        throws SQLException {
        var indexSql = new HashMap<String, String>();
        for (var definition : definitions) {
            if (definition.owner().equals(table.name())) {
                indexSql.put(definition.name(), definition.sql());
            }
        }

        List<Index> indexes = new ArrayList<>();
        List<Constraint> constraints = new ArrayList<>();
        boolean indexedPrimaryKey = readIndexes(table, indexSql, indexes, constraints);
        var source = table.sql() == null ? null : new SqliteSchemaSql(table.sql());
        List<Column> columns = readColumns(table, source, indexedPrimaryKey, constraints);
        readForeignKeys(table, constraints);
        if (source != null) {
            constraints.addAll(source.checks());
        }
        return new Table(table.name(), columns, constraints, triggers, indexes, table.sql());
    }

    private List<Column> readColumns(SqliteDefinition table, @Nullable SqliteSchemaSql source,
        boolean indexedPrimaryKey, List<Constraint> constraints) throws SQLException {
        List<Column> columns = new ArrayList<>();
        var primary = new TreeMap<Integer, String>();
        try (var statement = pragma("""
            SELECT name, type, "notnull", dflt_value, pk, hidden, SUM(pk > 0) OVER () AS pk_count
            FROM pragma_table_xinfo(?, ?) ORDER BY cid
            """, table.name(), table.namespace()); var rows = statement.executeQuery()) {
            while (rows.next()) {
                String name = rows.getString("name");
                String declaration = Objects.toString(rows.getString("type"), "");
                int key = rows.getInt("pk");
                if (key > 0) {
                    primary.put(key, name);
                }
                boolean rowId = !indexedPrimaryKey && key == 1 && rows.getInt("pk_count") == 1
                    && SqliteSql.sameIdentifier(declaration, "INTEGER");
                var value = columnValue(name, rows.getInt("hidden"), rows.getString("dflt_value"), source);
                columns.add(new Column(name, () -> declaration, rows.getInt("notnull") == 0 && !rowId, value));
            }
        }
        if (!primary.isEmpty()) {
            constraints.add(0, key(SqliteConstraintKind.PRIMARY_KEY, List.copyOf(primary.values())));
        }
        return columns;
    }

    private static @Nullable ColumnValue columnValue(String name, int hidden, @Nullable String defaultSql,
        @Nullable SqliteSchemaSql source) {
        if (source != null && (hidden == 2 || hidden == 3)) {
            return new GeneratedValue(source.generatedExpression(name), () -> hidden == 2 ? "VIRTUAL" : "STORED");
        }
        return defaultSql == null ? null : new DefaultValue(defaultSql);
    }

    private boolean readIndexes(SqliteDefinition table, Map<String, String> sources,
        List<Index> indexes, List<Constraint> constraints) throws SQLException {
        boolean indexedPrimaryKey = false;
        try (var statement = pragma("""
            SELECT name, "unique", origin, partial FROM pragma_index_list(?, ?) ORDER BY name
            """, table.name(), table.namespace()); var rows = statement.executeQuery()) {
            while (rows.next()) {
                String name = rows.getString("name");
                String origin = rows.getString("origin");
                indexedPrimaryKey |= origin.equals("pk");
                String source = sources.get(name);
                boolean unique = origin.equals("u");
                List<String> columns = new ArrayList<>();
                List<String> terms = new ArrayList<>();
                if (unique || source == null && sources.containsKey(name)) {
                    readIndexColumns(name, table.namespace(), columns, terms);
                }
                if (unique) {
                    constraints.add(key(SqliteConstraintKind.UNIQUE, columns));
                }
                if (sources.containsKey(name)) {
                    String expression = source == null
                        ? String.join(", ", terms) : new SqliteSchemaSql(source).indexTerms();
                    String predicate = rows.getInt("partial") != 0 && source != null
                        ? SqliteSql.afterKeyword(source, "WHERE").orElse(null) : null;
                    indexes.add(new Index(name, expression, rows.getInt("unique") != 0, predicate, source));
                }
            }
        }
        return indexedPrimaryKey;
    }

    private void readIndexColumns(String index, String namespace, List<String> columns, List<String> terms)
        throws SQLException {
        try (var statement = pragma("""
            SELECT name, "desc", coll FROM pragma_index_xinfo(?, ?)
            WHERE "key" = 1 AND name IS NOT NULL ORDER BY seqno
            """, index, namespace); var rows = statement.executeQuery()) {
            while (rows.next()) {
                String name = rows.getString("name");
                String term = quoteIdentifier(name);
                String collation = rows.getString("coll");
                if (collation != null) {
                    term += " COLLATE " + quoteIdentifier(collation);
                }
                columns.add(name);
                terms.add(rows.getInt("desc") == 0 ? term : term + " DESC");
            }
        }
    }

    private void readForeignKeys(SqliteDefinition table, List<Constraint> constraints) throws SQLException {
        try (var statement = pragma("""
            SELECT id, "table", "from", "to" FROM pragma_foreign_key_list(?, ?) ORDER BY id, seq
            """, table.name(), table.namespace()); var rows = statement.executeQuery()) {
            boolean next = rows.next();
            while (next) {
                int id = rows.getInt("id");
                String target = rows.getString("table");
                List<String> from = new ArrayList<>();
                List<String> to = new ArrayList<>();
                do {
                    from.add(rows.getString("from"));
                    if (rows.getString("to") != null) {
                        to.add(rows.getString("to"));
                    }
                    next = rows.next();
                } while (next && rows.getInt("id") == id);
                constraints.add(foreignKey(target, List.copyOf(from), List.copyOf(to)));
            }
        }
    }

    private static Constraint foreignKey(String target, List<String> from, List<String> to) {
        return new Constraint(null, SqliteConstraintKind.FOREIGN_KEY.withReference(target, from, to));
    }

    private View readView(SqliteDefinition definition, List<Trigger> triggers) throws SQLException {
        String source = definition.sql();
        String query = source == null ? "" : SqliteSql.afterKeyword(source, "AS").orElse("");
        List<String> columns = new ArrayList<>();
        try (var statement = pragma("""
            SELECT name FROM pragma_table_xinfo(?, ?) ORDER BY cid
            """, definition.name(), definition.namespace()); var rows = statement.executeQuery()) {
            while (rows.next()) {
                columns.add(rows.getString("name"));
            }
        } catch (SQLException e) {
            if ((e.getErrorCode() & 0xff) != SQLiteErrorCode.SQLITE_ERROR.code) {
                throw e;
            }
            // SQLite разрешает представления со ссылками на отсутствующие объекты.
        }
        return new View(definition.name(), query, columns, triggers, source);
    }

    private PreparedStatement pragma(String sql, String name, String namespace) throws SQLException {
        var statement = connection.prepareStatement(sql);
        try {
            statement.setString(1, name);
            statement.setString(2, namespace);
            return statement;
        } catch (SQLException e) {
            try {
                statement.close();
            } catch (SQLException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
    }

    private static Constraint key(ColumnConstraintKind kind, List<String> columns) {
        return new Constraint(null, kind.withColumns(columns));
    }
}
