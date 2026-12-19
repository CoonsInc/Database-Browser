package org.databasebrowser.sqlite.schema.read;

import static org.databasebrowser.sqlite.schema.read.SqliteSchemaCatalog.MAIN;
import static org.databasebrowser.sqlite.schema.read.SqliteSchemaCatalog.TEMP;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Schema;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.Trigger;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.schema.ObjectKind;
import org.databasebrowser.core.port.SchemaReader;
import org.databasebrowser.sqlite.jdbc.SqliteErrors;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaCatalog.Definition;
import org.databasebrowser.sqlite.sql.SqliteIdentifiers;

import org.jspecify.annotations.Nullable;
import org.sqlite.SQLiteConnection;

public final class SqliteSchemaReader implements SchemaReader {

    private static final String SAVEPOINT = "dbbrowser_schema_read";

    private final SQLiteConnection connection;
    private final SqliteSchemaCatalog catalog;
    private final SqliteTableReader tableReader;

    public SqliteSchemaReader(SQLiteConnection connection, SqliteSchemaCatalog catalog) {
        this.connection = connection;
        this.catalog = catalog;
        this.tableReader = new SqliteTableReader(catalog);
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
        return catalog.schemaVersion();
    }

    @Override
    public Object getDatabaseVersion() {
        return catalog.databaseVersion();
    }

    @Override
    public String defaultSchema() {
        return MAIN;
    }

    @Override
    public boolean sameIdentifier(String left, String right) {
        return SqliteIdentifiers.sameIdentifier(left, right);
    }

    private Database readTree() throws SQLException {
        var namespaces = catalog.databases().stream().map(SqliteSchemaCatalog.DatabaseFile::name).toList();
        List<Definition> entries = new ArrayList<>();

        for (String namespace : namespaces) {
            entries.addAll(catalog.definitions(namespace));
        }

        List<Definition> relations = entries.stream().filter(Definition::relation).toList();
        var triggers = readTriggers(entries, relations);
        var byNamespace = relations.stream().collect(Collectors.groupingBy(Definition::namespace));
        var indexes = entries.stream()
            .filter(entry -> entry.kind() == ObjectKind.INDEX)
            .collect(Collectors.groupingBy(Definition::indexOwner));

        List<Schema> schemas = new ArrayList<>();

        for (String namespace : namespaces) {
            List<Table> tables = new ArrayList<>();
            List<View> views = new ArrayList<>();

            for (var relation : byNamespace.getOrDefault(namespace, List.of())) {
                var children = triggers.byOwner().getOrDefault(relation, List.of());

                if (relation.kind() == ObjectKind.TABLE) {
                    var tableIndexes = indexes.getOrDefault(relation.reference(), List.of());
                    tables.add(tableReader.read(relation, children, tableIndexes));
                } else {
                    views.add(catalog.readView(relation, children));
                }
            }

            var unattached = triggers.unattached().getOrDefault(namespace, List.of());
            schemas.add(new Schema(namespace, tables, views, unattached));
        }

        return new Database(schemas, SqliteDependencyResolver.resolve(entries, relations));
    }

    private record Triggers(Map<Definition, List<Trigger>> byOwner, Map<String, List<Trigger>> unattached) {}

    private static Triggers readTriggers(List<Definition> entries, List<Definition> relations) {
        Map<Definition, List<Trigger>> triggers = new HashMap<>();
        Map<String, List<Trigger>> unattached = new HashMap<>();

        for (var entry : entries) {
            if (entry.kind() != ObjectKind.TRIGGER || entry.sql() == null) {
                continue;
            }

            var parser = new SqliteSchemaSql(entry.sql());
            var owner = triggerOwner(entry, parser.triggerOwnerNamespace(), relations);
            Trigger trigger = parser.trigger(entry);

            if (owner == null) {
                unattached.computeIfAbsent(entry.namespace(), key -> new ArrayList<>()).add(trigger);
            } else {
                triggers.computeIfAbsent(owner, key -> new ArrayList<>()).add(trigger);
            }
        }

        return new Triggers(triggers, unattached);
    }

    private static @Nullable Definition triggerOwner(Definition trigger,
        @Nullable String explicitNamespace, List<Definition> relations) {
        String namespace = explicitNamespace == null ? trigger.namespace() : explicitNamespace;
        Definition fallback = null;
        boolean ambiguous = false;

        for (var relation : relations) {
            if (!SqliteIdentifiers.sameIdentifier(relation.name(), trigger.owner())) {
                continue;
            }

            if (SqliteIdentifiers.sameIdentifier(relation.namespace(), namespace)) {
                return relation;
            }

            if (explicitNamespace == null && trigger.namespace().equals(TEMP)) {
                ambiguous |= fallback != null;
                fallback = relation;
            }
        }

        return ambiguous ? null : fallback;
    }
}
