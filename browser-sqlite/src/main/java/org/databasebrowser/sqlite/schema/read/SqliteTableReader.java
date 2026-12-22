package org.databasebrowser.sqlite.schema.read;

import static org.databasebrowser.sqlite.sql.SqliteIdentifiers.quoteIdentifier;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.Index;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.Trigger;
import org.databasebrowser.core.domain.columns.ColumnValue;
import org.databasebrowser.core.domain.columns.DefaultValue;
import org.databasebrowser.core.domain.columns.GeneratedValue;
import org.databasebrowser.core.domain.constraints.ColumnConstraintKind;
import org.databasebrowser.sqlite.domain.columns.SqliteDataType;
import org.databasebrowser.sqlite.domain.columns.SqliteGeneratedMode;
import org.databasebrowser.sqlite.domain.constraints.SqliteConstraintKind;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaCatalog.Definition;
import org.databasebrowser.sqlite.sql.SqliteIdentifiers;
import org.databasebrowser.sqlite.sql.SqliteTokenizer;

import org.jspecify.annotations.Nullable;

final class SqliteTableReader {

    private enum IndexOrigin {

        PRIMARY_KEY, UNIQUE, EXPLICIT;

        static IndexOrigin fromCode(String code) {
            return switch (code) {
                case "pk" -> PRIMARY_KEY;
                case "u" -> UNIQUE;
                default -> EXPLICIT;
            };
        }
    }

    private record Columns(List<Column> values, List<String> primaryKey) {}

    private record Indexes(List<Index> values, List<Constraint> uniqueConstraints, boolean indexedPrimaryKey) {}

    private record IndexColumns(List<String> names, List<String> terms) {

        static final IndexColumns EMPTY = new IndexColumns(List.of(), List.of());
    }

    private final SqliteSchemaCatalog catalog;

    SqliteTableReader(SqliteSchemaCatalog catalog) {
        this.catalog = catalog;
    }

    Table read(Definition table, List<Trigger> triggers, List<Definition> definitions) throws SQLException {
        var indexes = readIndexes(table, definitions);
        var source = table.sql() == null ? null : new SqliteSchemaSql(table.sql());
        var columns = readColumns(table, source, indexes.indexedPrimaryKey());

        List<Constraint> constraints = new ArrayList<>();

        if (!columns.primaryKey().isEmpty()) {
            constraints.add(key(SqliteConstraintKind.PRIMARY_KEY, columns.primaryKey()));
        }

        constraints.addAll(indexes.uniqueConstraints());
        constraints.addAll(readForeignKeys(table));

        if (source != null) {
            source.restoreKeyNames(constraints);
            constraints.addAll(source.checks());
        }

        return new Table(
            table.name(),
            columns.values(),
            constraints,
            triggers,
            indexes.values(),
            table.sql()
        );
    }

    private Columns readColumns(
        Definition table,
        @Nullable SqliteSchemaSql source,
        boolean indexedPrimaryKey
    ) throws SQLException {
        List<Column> columns = new ArrayList<>();
        var primary = new TreeMap<Integer, String>();

        try (var statement = catalog.pragma("""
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
                    && SqliteIdentifiers.sameIdentifier(declaration, SqliteDataType.INTEGER.name());
                var value = columnValue(name, rows.getInt("hidden"), rows.getString("dflt_value"), source);
                boolean nullable = rows.getInt("notnull") == 0 && !rowId;
                columns.add(new Column(name, SqliteDataType.fromDeclaration(declaration), nullable, value));
            }
        }

        return new Columns(List.copyOf(columns), List.copyOf(primary.values()));
    }

    private static @Nullable ColumnValue columnValue(
        String name,
        int hidden,
        @Nullable String defaultSql,
        @Nullable SqliteSchemaSql source
    ) {
        var mode = SqliteGeneratedMode.fromHiddenCode(hidden);

        if (source != null && mode != null) {
            return new GeneratedValue(source.generatedExpression(name), mode);
        }

        return defaultSql == null ? null : new DefaultValue(defaultSql);
    }

    private Indexes readIndexes(Definition table, List<Definition> definitions) throws SQLException {
        var sources = definitions.stream().collect(Collectors.toMap(Definition::name, Function.identity()));
        List<Index> indexes = new ArrayList<>();
        List<Constraint> constraints = new ArrayList<>();
        boolean indexedPrimaryKey = false;

        try (var statement = catalog.pragma("""
            SELECT name, "unique", origin, partial FROM pragma_index_list(?, ?) ORDER BY name
            """, table.name(), table.namespace()); var rows = statement.executeQuery()) {
            while (rows.next()) {
                String name = rows.getString("name");
                var origin = IndexOrigin.fromCode(rows.getString("origin"));
                indexedPrimaryKey |= origin == IndexOrigin.PRIMARY_KEY;

                var definition = sources.get(name);
                boolean uniqueConstraint = origin == IndexOrigin.UNIQUE;
                boolean implicit = definition != null && definition.sql() == null;
                var columns = uniqueConstraint || implicit
                    ? readIndexColumns(name, table.namespace()) : IndexColumns.EMPTY;

                if (uniqueConstraint) {
                    constraints.add(key(SqliteConstraintKind.UNIQUE, columns.names()));
                }

                if (definition == null) {
                    continue;
                }

                String source = definition.sql();
                String expression = source == null
                    ? String.join(", ", columns.terms())
                    : new SqliteSchemaSql(source).indexTerms();
                String predicate = rows.getInt("partial") != 0 && source != null
                    ? SqliteTokenizer.afterKeyword(source, "WHERE").orElse(null)
                    : null;

                indexes.add(new Index(name, expression, rows.getInt("unique") != 0, predicate, source));
            }
        }

        return new Indexes(List.copyOf(indexes), List.copyOf(constraints), indexedPrimaryKey);
    }

    private IndexColumns readIndexColumns(String index, String namespace) throws SQLException {
        List<String> columns = new ArrayList<>();
        List<String> terms = new ArrayList<>();

        try (var statement = catalog.pragma("""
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

        return new IndexColumns(List.copyOf(columns), List.copyOf(terms));
    }

    private List<Constraint> readForeignKeys(Definition table) throws SQLException {
        List<Constraint> constraints = new ArrayList<>();

        try (var statement = catalog.pragma("""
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

        return constraints;
    }

    private static Constraint foreignKey(String target, List<String> from, List<String> to) {
        return new Constraint(null, SqliteConstraintKind.FOREIGN_KEY.withReference(target, from, to));
    }

    private static Constraint key(ColumnConstraintKind kind, List<String> columns) {
        return new Constraint(null, kind.withColumns(columns));
    }
}
