package org.databasebrowser.sqlite;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.databasebrowser.core.application.DatabaseServices;
import org.databasebrowser.core.application.services.ConnectionService;
import org.databasebrowser.core.domain.columns.DefaultValue;
import org.databasebrowser.core.domain.columns.GeneratedValue;
import org.databasebrowser.core.domain.connections.ConnectionParam;
import org.databasebrowser.core.domain.connections.ConnectionValue;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.error.SessionClosedException;
import org.databasebrowser.core.domain.error.SqlExecutionException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.core.domain.plan.GroupNode;
import org.databasebrowser.core.domain.plan.PlanNode;
import org.databasebrowser.core.domain.plan.ScanNode;
import org.databasebrowser.core.domain.plan.SearchNode;
import org.databasebrowser.core.domain.plan.SortNode;
import org.databasebrowser.core.domain.plan.UnknownNode;
import org.databasebrowser.core.domain.plan.detail.DirectAccess;
import org.databasebrowser.core.domain.plan.detail.IndexAccess;
import org.databasebrowser.core.domain.plan.detail.PrimaryKeyAccess;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.sqlite.domain.plan.SqliteAutomaticIndexAccess;
import org.databasebrowser.sqlite.domain.plan.SqlitePlanMethod;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SqliteWindowFlowsTest {

    @TempDir
    Path folder;

    @Test
    void replacedCursorCannotSilentlyTruncateAnExport() {
        var timeout = Duration.ofSeconds(5);
        try (var browser = browser(); var connection = memory(browser);
             var result = connection.sql().executePaged("SELECT 1 UNION ALL SELECT 2", timeout, 1)) {
            assertFalse(result.page(0).complete());
            try (var next = connection.sql().execute("SELECT 3", timeout);
                 var export = result.exportCursor()) {
                assertFalse(export.fetch(1).complete());
                assertThrows(ConflictException.class, () -> export.fetch(1));
                assertThrows(ConflictException.class, () -> result.page(1));
                assertEquals(BigDecimal.valueOf(3), next.fetch(1).rows().get(0).valueAt(0));
            }
        }
    }

    @Test
    void pagedExecutionPreservesMetadataAndDoesNotRepeatWritesOnExport() {
        try (var browser = browser(); var connection = memory(browser)) {
            var sql = connection.sql();
            var timeout = Duration.ofSeconds(5);
            execute(connection, "CREATE TABLE sample(id INTEGER)");
            try (var insert = sql.executePaged("INSERT INTO sample VALUES (?)", timeout, 1, 10)) {
                assertTrue(insert.columns().isEmpty());
                assertEquals(1L, insert.rowsAffected().orElseThrow());
            }
            try (var result = sql.executePaged("INSERT INTO sample VALUES (?), (?) RETURNING id",
                    timeout, 1, 20, 30)) {
                assertEquals(List.of("id"), result.columns());
                assertFalse(result.page(0).complete());
                for (int pass = 0; pass < 2; pass++) {
                    try (var export = result.exportCursor()) {
                        assertEquals(BigDecimal.valueOf(20), export.fetch(1).rows().get(0).valueAt(0));
                        assertEquals(BigDecimal.valueOf(30), export.fetch(1).rows().get(0).valueAt(0));
                    }
                }
                assertTrue(result.page(1).complete());
                assertEquals(BigDecimal.valueOf(20), result.page(0).rows().get(0).valueAt(0));
            }
            assertEquals(BigDecimal.valueOf(3), execute(connection, "SELECT count(*) FROM sample")
                .rows().get(0).valueAt(0));
        }
    }

    @Test
    void opensFileAndReadOnlyConnectionAndReleasesThemOnShutdown() throws Exception {
        Path path = folder.resolve("проект #2026%.sqlite");
        var browser = browser();
        var values = List.of(new ConnectionValue("location", path.toString()));

        try (browser) {
            assertEquals(List.of("location", "readOnly", "busyTimeoutMs"), browser
                .availableParams("sqlite").stream().map(ConnectionParam::name).toList());

            try (var connection = browser.open("sqlite", "Работа", values)) {
                execute(connection, "CREATE TABLE people (id INTEGER)");
                execute(connection, "INSERT INTO people VALUES (8)");
            }

            var readOnly = browser.open("sqlite", "Просмотр", List.of(values.get(0),
                new ConnectionValue("readOnly", "true")));
            assertEquals("Просмотр", readOnly.displayName());
            assertEquals("sqlite", readOnly.adapterName());
            assertTrue(readOnly.readOnly());
            assertThrows(UnsupportedFeatureException.class,
                () -> readOnly.schema().prepareDropTable("main", "people"));
            assertEquals(BigDecimal.valueOf(8), execute(readOnly, "SELECT id FROM people").rows().get(0).valueAt(0));
            assertThrows(SqlExecutionException.class, () -> execute(readOnly, "DELETE FROM people"));

            browser.close();

            assertThrows(SessionClosedException.class, () -> execute(readOnly, "SELECT 1"));
        }

        Files.delete(path);

        assertFalse(Files.exists(path));
    }

    @Test
    void readsAndRestoresSqliteDefinitions() throws Exception {
        try (var browser = browser(); var connection = memory(browser)) {
            execute(connection, """
                CREATE TABLE items (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    source TEXT UNIQUE COLLATE NOCASE,
                    price DECIMAL(10, 2) DEFAULT 0,
                    "normalized" TEXT AS (lower(trim(source, '()'))) STORED,
                    size INTEGER GENERATED ALWAYS AS (length(source)) VIRTUAL
                )
                """);
            execute(
                connection,
                "CREATE INDEX item_key ON items (lower(source) COLLATE NOCASE DESC) WHERE source IS NOT NULL"
            );
            execute(connection, "CREATE VIEW item_view AS SELECT source, size FROM items");
            execute(connection, """
                CREATE TEMP TRIGGER view_update INSTEAD OF UPDATE OF source, "size" ON main.item_view
                WHEN NEW.source <> 'BEGIN'
                BEGIN
                    UPDATE items SET source = NEW.source WHERE source = OLD.source;
                END
                """);

            var schema = connection.schema().readSchema().schemas().stream().filter(s -> s.name().equals("main"))
                .findFirst().orElseThrow();
            var items = schema.tables().get(0);

            assertEquals("DECIMAL(10, 2)", items.columns().get(2).type().name());
            assertEquals(new DefaultValue("0"), items.columns().get(2).value());

            var normalized = assertInstanceOf(GeneratedValue.class, items.columns().get(3).value());

            assertEquals("lower(trim(source, '()'))", normalized.expression());
            assertEquals("STORED", normalized.mode().type());

            var virtual = assertInstanceOf(GeneratedValue.class, items.columns().get(4).value());

            assertEquals("VIRTUAL", virtual.mode().type());

            var index = items.indexes().stream().filter(i -> i.name().equals("item_key")).findFirst().orElseThrow();

            assertEquals("lower(source) COLLATE NOCASE DESC", index.terms());
            assertEquals("source IS NOT NULL", index.predicate());

            var trigger = schema.views().get(0).triggers().get(0);

            assertEquals("temp", trigger.sourceSchema());
            assertEquals(List.of("source", "size"), trigger.event().columns());
            assertEquals("INSTEAD OF", trigger.timing().type());
            assertEquals("NEW.source <> 'BEGIN'", trigger.whenExpression());

            String ddl = connection.schema().exportDdl();

            assertTrue(ddl.contains("AUTOINCREMENT"));
            assertTrue(ddl.contains("COLLATE NOCASE"));
            assertFalse(ddl.contains("sqlite_autoindex"));

            try (var restored = DriverManager.getConnection("jdbc:sqlite::memory:");
                 var statement = restored.createStatement()) {
                statement.executeLargeUpdate(ddl);
                statement.executeUpdate("INSERT INTO items(source) VALUES ('old')");
                statement.executeUpdate("UPDATE item_view SET source = 'new' WHERE source = 'old'");

                try (var result = statement.executeQuery("SELECT source FROM items")) {
                    assertTrue(result.next());
                    assertEquals("new", result.getString(1));
                }
            }
        }
    }

    @Test
    void readsPagesAndKeepsValuesInTheirColumns() {
        try (var browser = browser(); var connection = memory(browser)) {
            var service = connection.sql();

            try (var cursor = service.execute("""
                    WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM seq WHERE n<250)
                    SELECT n AS same, 2 AS same, NULL AS missing, X'ff00' AS binary FROM seq
                    """, Duration.ofSeconds(30))) {
                var first = cursor.fetch(100);

                assertEquals(List.of("same", "same", "missing", "binary"), cursor.columns());
                assertEquals(100, first.rows().size());
                assertFalse(first.complete());
                assertEquals(BigDecimal.ONE, first.rows().get(0).valueAt(0));
                assertEquals(BigDecimal.valueOf(2), first.rows().get(0).valueAt(1));
                assertNull(first.rows().get(0).valueAt(2));
                assertArrayEquals(new byte[] {(byte) 255, 0}, (byte[]) first.rows().get(0).valueAt(3));

                var next = cursor.fetch(100);

                assertEquals(BigDecimal.valueOf(101), next.rows().get(0).valueAt(0));
                assertFalse(next.complete());

                var last = cursor.fetch(100);

                assertEquals(50, last.rows().size());
                assertTrue(last.complete());
                assertEquals(BigDecimal.valueOf(250), last.rows().get(49).valueAt(0));
            }
        }
    }

    @Test
    void replacesThePreviousCursorWhenAnotherQueryStarts() {
        try (var browser = browser(); var connection = memory(browser)) {
            var service = connection.sql();

            try (var first = service.execute("SELECT 1 UNION ALL SELECT 2", Duration.ofSeconds(30))) {
                assertFalse(first.fetch(1).complete());

                try (var second = service.execute("SELECT 4 UNION ALL SELECT 5", Duration.ofSeconds(30))) {
                    assertTrue(first.fetch(1).complete());
                    assertEquals(BigDecimal.valueOf(4), second.fetch(1).rows().get(0).valueAt(0));
                    assertEquals(BigDecimal.valueOf(5), second.fetch(1).rows().get(0).valueAt(0));
                }
            }
        }
    }

    @Test
    void cancelsRunningSqlAndStartsTheNextQueryNormally() throws Exception {
        var worker = Executors.newSingleThreadExecutor();

        try (var browser = browser(); var connection = memory(browser)) {
            var ready = new java.util.concurrent.SynchronousQueue<Thread>();
            var active = worker.submit(() -> {
                ready.put(Thread.currentThread());

                try (var cursor = connection.sql().execute("""
                    WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM seq WHERE n<1000000000)
                    SELECT sum(n) FROM seq
                    """, Duration.ofSeconds(30))) {
                    return cursor.fetch(100);
                }
            });
            var running = ready.poll(5, TimeUnit.SECONDS);

            assertNotNull(running);
            assertThrows(java.util.concurrent.TimeoutException.class, () -> active.get(150, TimeUnit.MILLISECONDS));

            running.interrupt();
            var result = assertThrows(ExecutionException.class, () -> active.get(2, TimeUnit.SECONDS));

            assertInstanceOf(OperationCancelledException.class, result.getCause());
            assertEquals(BigDecimal.ONE, execute(connection, "SELECT 1").rows().get(0).valueAt(0));
        } finally {
            worker.shutdownNow();
        }
    }

    @Test
    void preservesTheConfiguredBusyTimeoutAfterRunningSql() {
        try (var browser = browser(); var connection = memory(browser)) {
            execute(connection, "PRAGMA main.\"busy_timeout\" = 1500");
            execute(connection, "SELECT 1");

            assertEquals(BigDecimal.valueOf(1500),
                execute(connection, "PRAGMA busy_timeout").rows().get(0).valueAt(0));
        }
    }

    @Test
    void interruptsSqlWaitingForAnotherWriter() throws Exception {
        Path path = folder.resolve("locked.sqlite");
        var worker = Executors.newSingleThreadExecutor();
        var parameters = List.of(
            new ConnectionValue("location", path.toString()),
            new ConnectionValue("busyTimeoutMs", "10000")
        );

        try (var browser = browser();
             var connection = browser.open("sqlite", "Работа", parameters);
             var holder = DriverManager.getConnection("jdbc:sqlite:" + path)) {
            execute(connection, "CREATE TABLE locked (id INTEGER)");
            holder.setAutoCommit(false);

            try (var statement = holder.createStatement()) {
                statement.executeUpdate("INSERT INTO locked VALUES (1)");
            }

            try {
                var ready = new java.util.concurrent.SynchronousQueue<Thread>();
                var blocked = worker.submit(() -> {
                    ready.put(Thread.currentThread());

                    return execute(connection, "INSERT INTO locked VALUES (2)");
                });
                var running = ready.poll(5, TimeUnit.SECONDS);

                assertNotNull(running);
                assertThrows(java.util.concurrent.TimeoutException.class,
                    () -> blocked.get(150, TimeUnit.MILLISECONDS));
                running.interrupt();
                var result = assertThrows(ExecutionException.class, () -> blocked.get(2, TimeUnit.SECONDS));

                assertInstanceOf(OperationCancelledException.class, result.getCause());
            } finally {
                holder.rollback();
            }

            execute(connection, "INSERT INTO locked VALUES (3)");

            assertEquals(BigDecimal.valueOf(3), execute(connection, "SELECT id FROM locked").rows().get(0).valueAt(0));
        } finally {
            worker.shutdownNow();
        }
    }

    @Test
    void executesScriptsAtomicallyAndExplainsWithoutRunningTheCommand() {
        try (var browser = browser(); var connection = memory(browser)) {
            execute(connection, "CREATE VIEW v AS SELECT 0; DROP VIEW v; CREATE VIEW v AS SELECT ';';");

            assertEquals(";", execute(connection, "SELECT * FROM v").rows().get(0).valueAt(0));
            assertThrows(SqlExecutionException.class,
                () -> execute(connection, "DROP VIEW v; CREATE WRONG v"));
            assertEquals(";", execute(connection, "SELECT * FROM v").rows().get(0).valueAt(0));

            execute(connection, """
                CREATE TABLE log (value);
                CREATE TRIGGER log_value AFTER INSERT ON log
                BEGIN
                    SELECT CASE WHEN NEW.value = 'skip' THEN NULL ELSE ';' END;
                END;
                INSERT INTO log VALUES (';');
                """);

            assertEquals(";", execute(connection, "SELECT value FROM log").rows().get(0).valueAt(0));

            execute(connection, "CREATE TABLE items (id INTEGER PRIMARY KEY)");
            execute(connection, "INSERT INTO items VALUES (1)");

            assertThrows(SqlExecutionException.class,
                () -> execute(connection, "INSERT INTO items VALUES (2); INSERT OR ROLLBACK INTO items VALUES (1)"));
            assertThrows(UnsupportedFeatureException.class,
                () -> execute(connection, "INSERT INTO items VALUES (2); COMMIT"));
            var service = connection.sql();
            var plan = service.explain("DELETE FROM items WHERE id = ?",
                Duration.ofSeconds(2), false, 1);
            assertTrue(plan.stream().anyMatch(node -> node.raw().contains("items")));
            assertEquals(BigDecimal.ONE, execute(connection, "SELECT count(*) FROM items").rows().get(0).valueAt(0));

            assertThrows(UnsupportedFeatureException.class,
                () -> service.explain("PRAGMA user_version=9", Duration.ofSeconds(2), false));
            assertEquals(BigDecimal.ZERO, execute(connection, "PRAGMA user_version").rows().get(0).valueAt(0));
        }
    }

    @Test
    void exposesTypedExplainNodesAndRetainsUnknownSubtrees() {
        try (var browser = browser(); var connection = memory(browser)) {
            execute(connection, "CREATE TABLE items (id INTEGER PRIMARY KEY, label TEXT, amount INTEGER)");
            execute(connection, "CREATE INDEX items_label ON items(label)");

            var scan = assertInstanceOf(ScanNode.class,
                explain(connection, "SELECT amount FROM items NOT INDEXED").get(0));
            assertEquals("items", scan.source());
            assertInstanceOf(DirectAccess.class, scan.accessPath());

            var indexScan = assertInstanceOf(ScanNode.class,
                explain(connection, "SELECT label FROM items INDEXED BY items_label").get(0));
            assertEquals("items", indexScan.source());
            assertTrue(indexScan.raw().startsWith("SCAN "));
            assertEquals(new IndexAccess("items_label", true), indexScan.accessPath());

            var indexSearch = assertInstanceOf(SearchNode.class,
                explain(connection, "SELECT label FROM items WHERE label = 'a'").get(0));
            assertEquals("items", indexSearch.source());
            assertEquals(indexScan.accessPath(), indexSearch.accessPath());
            assertEquals("label=?", indexSearch.condition());
            assertTrue(indexSearch.raw().startsWith("SEARCH "));

            var lookup = assertInstanceOf(SearchNode.class,
                explain(connection, "SELECT amount FROM items WHERE id = 1").get(0));
            assertEquals("items", lookup.source());
            assertEquals("rowid=?", lookup.condition());
            assertInstanceOf(PrimaryKeyAccess.class, lookup.accessPath());

            var sort = explain(connection, "SELECT amount FROM items ORDER BY amount").stream()
                .filter(SortNode.class::isInstance).map(SortNode.class::cast).findFirst().orElseThrow();
            assertEquals(Optional.of(SqlitePlanMethod.TEMPORARY_BTREE), sort.method());

            var group = explain(connection, "SELECT amount, count(*) FROM items GROUP BY amount").stream()
                .filter(GroupNode.class::isInstance).map(GroupNode.class::cast).findFirst().orElseThrow();
            assertEquals(Optional.of(SqlitePlanMethod.TEMPORARY_BTREE), group.method());

            execute(connection, "CREATE TABLE labels (label TEXT)");

            var automatic = explain(connection, """
                SELECT labels.label FROM items CROSS JOIN labels ON labels.label = items.label
                """).stream().filter(SearchNode.class::isInstance).map(SearchNode.class::cast)
                .findFirst().orElseThrow();
            assertEquals("labels", automatic.source());
            assertEquals(new SqliteAutomaticIndexAccess(true), automatic.accessPath());

            var compound = assertInstanceOf(UnknownNode.class,
                explain(connection, "SELECT amount FROM items UNION ALL SELECT amount FROM items").get(0));
            assertEquals("COMPOUND QUERY", compound.raw());
            assertFalse(compound.children().isEmpty());
            assertTrue(compound.children().stream().flatMap(child -> child.children().stream())
                .anyMatch(ScanNode.class::isInstance));
        }
    }

    private static List<PlanNode> explain(DatabaseServices connection, String sql) {
        var service = connection.sql();

        return service.explain(sql, Duration.ofSeconds(2), false);
    }

    private static ConnectionService browser() {
        return new ConnectionService(Map.of(SqliteAdapterFactory.ID, new SqliteAdapterFactory()), (path, text) -> {});
    }

    private static DatabaseServices memory(ConnectionService browser) {
        return browser.open("sqlite", "Память", List.of(new ConnectionValue("location", ":memory:")));
    }

    private static SqlBatch execute(DatabaseServices connection, String sql) {
        var service = connection.sql();

        try (var cursor = service.execute(sql, Duration.ofSeconds(30))) {
            return cursor.fetch(100);
        }
    }
}
