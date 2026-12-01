package org.databasebrowser.sqlite;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.databasebrowser.core.application.schema.Preparation;
import org.databasebrowser.core.application.schema.SchemaService;
import org.databasebrowser.core.application.session.BrowserSessions;
import org.databasebrowser.core.application.session.SessionUseCases;
import org.databasebrowser.core.application.sql.SqlOptions;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.DataType;
import org.databasebrowser.core.domain.Index;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.connections.ConnectionValue;
import org.databasebrowser.core.domain.constraints.ColumnsDetail;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.databasebrowser.core.port.schema.*;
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
            assertEquals("SQLite", session.databaseInfo().product());
            assertFalse(session.capabilities().analyze());

            var table = ref(session, ObjectKind.TABLE, "items");
            var index = ref(session, ObjectKind.INDEX, "items_key");
            var view = ref(session, ObjectKind.VIEW, "items_view");
            sql(session, "CREATE TABLE items (id INTEGER)");
            apply(schema, schema.prepareChange(new ColumnEdit(ChangeKind.ADD_COLUMN, table, null,
                new Column("source", new DataType("TEXT"), true, null))));
            apply(schema, schema.prepareChange(new ColumnEdit(ChangeKind.ALTER_COLUMN, table, "source",
                new Column("label", new DataType("TEXT"), true, null))));
            assertEquals(ErrorCode.UNSUPPORTED, assertThrows(CoreException.class,
                () -> schema.prepareChange(new ColumnEdit(ChangeKind.ALTER_COLUMN, table, "label",
                    new Column("label", new DataType("INTEGER"), true, null)))).code());

            var indexSpec = new Index("items_key", "id DESC", false, "id > 0", null);
            apply(schema, schema.prepareChange(new IndexEdit(ChangeKind.CREATE_INDEX, index, "items", indexSpec)));
            assertTrue(schema.readObjectDefinition(index).sql().contains("id DESC"));
            apply(schema, schema.prepareChange(new ViewEdit(ChangeKind.CREATE_VIEW, view, view("SELECT id FROM items"))));
            var replacement = schema.prepareChange(new ViewEdit(ChangeKind.ALTER_VIEW, view, view("SELECT label FROM items")));
            assertEquals(List.of("DROP VIEW", "CREATE VIEW"), replacement.preview().operations().stream()
                .map(operation -> operation.sql().split(" ", 3)[0] + " " + operation.sql().split(" ", 3)[1]).toList());
            apply(schema, replacement);
            assertEquals(List.of("label"), sql(session, "SELECT * FROM items_view").columns());

            apply(schema, schema.prepareChange(new ViewEdit(ChangeKind.DROP_VIEW, view, null)));
            apply(schema, schema.prepareChange(new IndexEdit(ChangeKind.DROP_INDEX, index, null, null)));
            apply(schema, schema.prepareChange(new ColumnEdit(ChangeKind.DROP_COLUMN, table, "label", null)));
            assertEquals(List.of("id"), sql(session, "SELECT * FROM items").columns());
            apply(schema, schema.prepareChange(new TableEdit(ChangeKind.DROP_TABLE, table, null)));
            assertTrue(schema.definitions().isEmpty());
        }
    }

    @Test
    void aggregatesFieldErrorsAndKeepsTheOriginalConstraintRow() {
        try (var browser = browser(); var session = open(browser)) {
            var schema = session.schema();
            var primary = schema.primaryKeyKind().orElseThrow();
            var table = new Table("bad", List.of(new Column("a", new DataType(""), true, null),
                new Column("A", new DataType("TEXT"), true, null)), List.of(
                    new Constraint(null, primary, (ColumnsDetail) () -> List.of("missing")),
                    new Constraint("duplicate", primary, (ColumnsDetail) () -> List.of("a")),
                    new Constraint("DUPLICATE", primary, (ColumnsDetail) () -> List.of("a"))),
                List.of(), List.of(), null);

            var checked = schema.prepareCreateTable(table);
            assertTrue(checked.planId().isEmpty());
            assertTrue(checked.problems().stream().anyMatch(p -> p.code().equals("unknown_column")));
            assertTrue(checked.problems().stream().anyMatch(p -> p.code().equals("multiple_primary_keys")));
            assertTrue(checked.problems().stream().anyMatch(p -> p.path().equals("table.constraints[2].name")));
            assertTrue(checked.problems().stream().anyMatch(p -> p.path().equals("table.columns[1].name")));
            assertTrue(schema.definitions().isEmpty());
        }
    }

    @Test
    void expandsDependenciesAndSavesExactlyTheShownDdl() throws Exception {
        try (var browser = browser(); var session = open(browser); var other = open(browser)) {
            var schema = session.schema();
            sql(session, "CREATE TABLE parent (id INTEGER PRIMARY KEY AUTOINCREMENT)");
            sql(session, "CREATE TABLE child (value TEXT COLLATE NOCASE, parent INTEGER REFERENCES parent(id))");
            sql(session, "CREATE VIEW items_view AS SELECT * FROM \"child\"");
            var parent = ref(session, ObjectKind.TABLE, "parent");
            var child = ref(session, ObjectKind.TABLE, "child");
            var view = ref(session, ObjectKind.VIEW, "items_view");

            assertEquals(List.of(child), schema.findDependencies(view).requires());
            assertEquals(List.of(child), schema.findDependencies(parent).usedBy());
            assertEquals(ErrorCode.WRONG_SESSION,
                assertThrows(CoreException.class, () -> other.schema().readObjectDefinition(view)).code());

            var selected = schema.previewDdl(List.of(view), false);
            assertTrue(selected.sql().contains("CREATE VIEW"));
            assertFalse(selected.sql().contains("CREATE TABLE"));
            assertFalse(selected.independentlyRestorable());

            var expanded = schema.previewDdl(List.of(view), true);
            assertTrue(expanded.sql().contains("AUTOINCREMENT"));
            assertTrue(expanded.sql().contains("COLLATE NOCASE"));
            assertTrue(expanded.sql().contains("CREATE VIEW"));
            sql(session, "DROP VIEW items_view");
            Path target = folder.resolve("selection.sql");
            schema.saveDdlPreview(target, expanded);
            assertEquals(expanded.sql(), Files.readString(target));
        }
    }

    @Test
    void appliesAPlanOnceUnderConcurrentConfirmationAndRejectsOtherSessions() throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        try (var browser = browser(); var session = open(browser); var other = open(browser)) {
            var schema = session.schema();
            var table = new Table("once_only", List.of(new Column("id", new DataType(""), true, null)), List.of(),
                List.of(), List.of(), null);
            var id = schema.prepareCreateTable(table).planId().orElseThrow();
            assertEquals(ErrorCode.WRONG_SESSION,
                assertThrows(CoreException.class, () -> other.schema().applyChange(id)).code());
            var start = new CountDownLatch(1);
            var first = pool.submit(() -> applyAfter(schema, id, start));
            var second = pool.submit(() -> applyAfter(schema, id, start));
            start.countDown();
            assertEquals(1, List.of(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS))
                .stream().filter(Boolean::booleanValue).count());
            assertEquals(1, schema.definitions().size());
            assertEquals("", schema.readSchema().schemas().get(0).tables().get(0).columns().get(0).type().name());
        } finally {
            pool.shutdownNow();
        }
    }

    private static boolean applyAfter(SchemaService schema, java.util.UUID id, CountDownLatch start)
        throws InterruptedException {
        start.await();
        try {
            schema.applyChange(id);
            return true;
        } catch (CoreException e) {
            assertEquals(ErrorCode.ALREADY_APPLIED, e.code());
            return false;
        }
    }

    private static void apply(SchemaService schema, Preparation preparation) {
        assertTrue(preparation.planId().isPresent(), () -> preparation.toString());
        schema.applyChange(preparation.planId().orElseThrow());
    }

    private static org.databasebrowser.core.application.sql.SqlResult sql(SessionUseCases session, String command) {
        var sql = session.sql();
        return sql.execute(sql.newOperationId(), command, SqlOptions.defaults(10), () -> false);
    }

    private static BrowserSessions browser() {
        return new BrowserSessions(Map.of("sqlite", new SqliteAdapterFactory()), (target, ddl) -> {
            try {
                Files.writeString(target, ddl);
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    private static SessionUseCases open(BrowserSessions browser) {
        return browser.open("sqlite", "Test", List.of(new ConnectionValue("location", ":memory:")));
    }

    private static SchemaObjectRef ref(SessionUseCases session, ObjectKind kind, String name) {
        return new SchemaObjectRef(session.id(), "main", kind, name);
    }

    private static View view(String sql) {
        return new View("items_view", sql, List.of(), List.of(), null);
    }
}
