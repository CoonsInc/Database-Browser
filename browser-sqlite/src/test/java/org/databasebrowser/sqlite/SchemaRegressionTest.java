package org.databasebrowser.sqlite;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.databasebrowser.core.application.DatabaseServices;
import org.databasebrowser.core.application.services.ConnectionService;
import org.databasebrowser.core.application.services.SchemaService;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.Index;
import org.databasebrowser.core.domain.SchemaChangeDraft;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.connections.ConnectionValue;
import org.databasebrowser.core.domain.constraints.ColumnConstraintKind;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.ResourceNotFoundException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.core.domain.schema.ObjectKind;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SchemaRegressionTest {
    @TempDir
    Path folder;

    @Test
    void appliesColumnIndexViewAndTableChangesThroughTheSameWorkflow() {
        try (var browser = browser(); var session = open(browser)) {
            var schema = session.schema();
            assertTrue(session.checkConnection());
            assertEquals("sqlite", session.adapterName());

            sql(session, "CREATE TABLE items (id INTEGER)");
            apply(schema, schema.prepareAddColumn("main", "items",
                new Column("source", () -> "TEXT", true, null)));
            apply(schema, schema.prepareRenameColumn("main", "items", "source", "label"));

            var indexSpec = new Index("items_key", "id DESC", false, "id > 0", null);
            apply(schema, schema.prepareCreateIndex("main", "items", indexSpec));
            assertTrue(schema.readSchema().schemas().get(0).tables().get(0).indexes().get(0).sourceSql().contains("id DESC"));
            apply(schema, schema.prepareCreateView("main", view("SELECT id FROM items")));
            var replacement = schema.prepareReplaceView("main", view("SELECT label FROM items"));
            assertEquals(List.of("DROP VIEW", "CREATE VIEW"), List.of(replacement.ddl().split(";\n\n")).stream()
                .map(operation -> operation.split(" ", 3)[0] + " " + operation.split(" ", 3)[1]).toList());
            apply(schema, replacement);
            assertEquals(List.of("label"), columns(session, "SELECT * FROM items_view"));

            apply(schema, schema.prepareDropView("main", "items_view"));
            apply(schema, schema.prepareDropIndex("main", "items_key"));
            apply(schema, schema.prepareDropColumn("main", "items", "label"));
            assertEquals(List.of("id"), columns(session, "SELECT * FROM items"));
            apply(schema, schema.prepareDropTable("main", "items"));
            assertTrue(schema.readSchema().schemas().get(0).tables().isEmpty());
        }
    }

    @Test
    void checksTheRequestedChangeInsteadOfBlockingAllEditsToVirtualTables() {
        try (var browser = browser(); var connection = open(browser)) {
            var schema = connection.schema();
            sql(connection, "CREATE VIRTUAL TABLE entries USING fts5(body)");

            var addColumn = schema.prepareAddColumn("main", "entries", new Column("extra", () -> "TEXT", true, null));
            assertTrue(addColumn.blocked());

            apply(schema, schema.prepareDropTable("main", "entries"));
            assertThrows(ResourceNotFoundException.class, () -> schema.prepareDropTable("main", "entries"));
        }
    }

    @Test
    void rejectsInvalidFieldsBeforeApplyingSql() {
        try (var browser = browser(); var session = open(browser)) {
            var schema = session.schema();
            var primary = (ColumnConstraintKind) session.vocabulary().availableConstraintKinds().get(0);
            var table = new Table("bad", List.of(new Column("a", () -> "", true, null),
                new Column("A", () -> "TEXT", true, null)), List.of(
                    new Constraint(null, primary.withColumns(List.of("missing"))),
                    new Constraint("duplicate", primary.withColumns(List.of("a"))),
                    new Constraint("DUPLICATE", primary.withColumns(List.of("a")))),
                List.of(), List.of(), null);

            var invalid = assertThrows(InvalidInputException.class, () -> schema.prepareCreateTable(table));
            assertTrue(invalid.getMessage().contains("table.columns[1].name"));
            assertTrue(schema.readSchema().schemas().get(0).tables().isEmpty());
        }
    }

    @Test
    void findsDependenciesAndSavesTheWholeSchema() throws Exception {
        try (var browser = browser(); var session = open(browser); var otherBrowser = browser(); var other = open(otherBrowser)) {
            var schema = session.schema();
            sql(session, "CREATE TABLE parent (id INTEGER PRIMARY KEY AUTOINCREMENT)");
            sql(session, "CREATE TABLE child (value TEXT COLLATE NOCASE, parent INTEGER REFERENCES parent(id))");
            sql(session, "CREATE VIEW items_view AS SELECT * FROM \"child\"");
            var parent = ref(ObjectKind.TABLE, "parent");
            var child = ref(ObjectKind.TABLE, "child");
            var view = ref(ObjectKind.VIEW, "items_view");

            assertEquals(List.of(child), schema.findDependencies(view).requires());
            assertEquals(List.of(child), schema.findDependencies(parent).usedBy());
            assertEquals(List.of(child), schema.readSchema().sqlReferences().get(view));

            sql(session, """
                CREATE TRIGGER child_insert AFTER INSERT ON child
                BEGIN INSERT INTO parent (id) VALUES (NULL); END
                """);
            var trigger = ref(ObjectKind.TRIGGER, "child_insert");
            assertEquals(List.of(parent), schema.readSchema().sqlReferences().get(trigger));
            assertEquals(List.of(child, parent), schema.findDependencies(trigger).requires());
            assertThrows(ResourceNotFoundException.class, () -> other.schema().findDependencies(view));
            sql(other, "CREATE VIEW items_view AS SELECT 1");
            assertTrue(other.schema().exportDdl().contains("SELECT 1"));

            var ddl = schema.exportDdl();
            assertTrue(ddl.contains("AUTOINCREMENT"));
            assertTrue(ddl.contains("COLLATE NOCASE"));
            assertTrue(ddl.contains("CREATE VIEW"));
            sql(session, "DROP VIEW items_view");
            Path target = folder.resolve("schema.sql");
            schema.saveDdl(target, ddl);
            assertEquals(ddl, Files.readString(target));
        }
    }

    @Test
    void includesAttachedDatabaseInstructionsInTheDdlScript() {
        try (var browser = browser(); var connection = open(browser)) {
            sql(connection, "ATTACH DATABASE ':memory:' AS archive");
            assertTrue(connection.schema().exportDdl().isBlank());
            sql(connection, "CREATE TABLE archive.items (id INTEGER)");

            var ddl = connection.schema().exportDdl();
            assertTrue(ddl.contains("-- Attach the databases using their original schema names before restoring."));
            assertTrue(ddl.contains("CREATE TABLE \"archive\".items"));
        }
    }

    @Test
    void reusesTheSchemaSnapshotUntilItsStructureChanges() {
        try (var browser = browser(); var connection = open(browser)) {
            var schema = connection.schema();
            assertTrue(schema.exportDdl().isBlank());
            sql(connection, "CREATE TABLE items (id INTEGER)");
            var first = schema.readSchema();

            sql(connection, "INSERT INTO items VALUES (1)");
            assertSame(first, schema.readSchema());
            var draft = schema.prepareAddColumn("main", "items", new Column("label", () -> "TEXT", true, null));
            assertSame(first, schema.readSchema());
            schema.applyChange(draft);

            var afterDdl = schema.readSchema();
            assertNotSame(first, afterDdl);
            assertEquals(List.of("id", "label"), afterDdl.schemas().get(0).tables().get(0).columns().stream()
                .map(Column::name).toList());
            assertSame(afterDdl, schema.readSchema());
            assertNotSame(afterDdl, schema.refreshSchema());
        }
    }

    @Test
    void refusesToReplaceAViewThatOwnsATrigger() {
        try (var browser = browser(); var connection = open(browser)) {
            sql(connection, "CREATE VIEW items_view AS SELECT 1 AS id");
            sql(connection, "CREATE TRIGGER update_items INSTEAD OF UPDATE ON items_view BEGIN SELECT 1; END;");
            assertThrows(UnsupportedFeatureException.class,
                () -> connection.schema().prepareReplaceView("main", view("SELECT 2 AS id")));
        }
    }

    @Test
    void rejectsTheSameDraftAfterConcurrentSchemaChange() throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        try (var browser = browser(); var session = open(browser)) {
            var schema = session.schema();
            var table = new Table("once_only", List.of(new Column("id", () -> "", true, null)), List.of(),
                List.of(), List.of(), null);
            var draft = schema.prepareCreateTable(table);
            var start = new CountDownLatch(1);
            var first = pool.submit(() -> applyAfter(schema, draft, start));
            var second = pool.submit(() -> applyAfter(schema, draft, start));
            start.countDown();
            assertEquals(1, List.of(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS))
                .stream().filter(Boolean::booleanValue).count());
            assertEquals(1, schema.readSchema().schemas().get(0).tables().size());
            assertEquals("", schema.readSchema().schemas().get(0).tables().get(0).columns().get(0).type().name());
        } finally {
            pool.shutdownNow();
        }
    }

    private static boolean applyAfter(SchemaService schema, SchemaChangeDraft draft, CountDownLatch start)
        throws InterruptedException {
        start.await();
        try {
            schema.applyChange(draft);
            return true;
        } catch (ConflictException e) {
            return false;
        }
    }

    private static void apply(SchemaService schema, SchemaChangeDraft draft) {
        assertFalse(draft.blocked(), () -> draft.toString());
        schema.applyChange(draft);
    }

    private static void sql(DatabaseServices session, String command) {
        assertTrue(columns(session, command).isEmpty());
    }

    private static List<String> columns(DatabaseServices session, String command) {
        try (var cursor = session.sql().execute(command, Duration.ofSeconds(30))) {
            return cursor.columns();
        }
    }

    private static ConnectionService browser() {
        return new ConnectionService(Map.of("sqlite", new SqliteAdapterFactory()), (target, ddl) -> {
            try {
                Files.writeString(target, ddl);
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    private static DatabaseServices open(ConnectionService browser) {
        return browser.open("sqlite", "Test", List.of(new ConnectionValue("location", ":memory:")));
    }

    private static SchemaObjectRef ref(ObjectKind kind, String name) {
        return new SchemaObjectRef("main", kind, name);
    }

    private static View view(String sql) {
        return new View("items_view", sql, List.of(), List.of(), null);
    }
}
