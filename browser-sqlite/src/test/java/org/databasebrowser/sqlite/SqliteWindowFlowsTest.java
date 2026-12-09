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
import org.databasebrowser.core.domain.connections.ConnectionParam;
import org.databasebrowser.core.domain.connections.ConnectionValue;
import org.databasebrowser.core.domain.error.BusyTimeoutException;
import org.databasebrowser.core.domain.error.ConnectionException;
import org.databasebrowser.core.domain.error.InvalidInputException;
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
import org.databasebrowser.sqlite.domain.plan.detail.SqliteAutomaticIndexAccess;
import org.databasebrowser.sqlite.domain.plan.detail.SqlitePlanMethod;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SqliteWindowFlowsTest {
    @TempDir
    Path folder;

    @Test
    void opensFileAndReadOnlyConnectionAndReleasesThemOnShutdown() throws Exception {
        Path path = folder.resolve("проект #2026%.sqlite");
        var location = new ConnectionValue("location", path.toString());
        var browser = browser();
        var timeout = Duration.ofSeconds(30);

        try (browser) {
            assertEquals(List.of("location", "readOnly", "busyTimeoutMs"), browser
                .availableParams("sqlite").stream().map(ConnectionParam::name).toList());
            try (var connection = browser.open("sqlite", "Работа", List.of(location))) {
                assertTrue(connection.checkConnection());
                assertFalse(connection.readOnly());
                try (var result = connection.sql().execute("CREATE TABLE people (id INTEGER)", timeout)) {
                    assertTrue(result.fetch(1).complete());
                }
            }
            var readOnly = browser.open("sqlite", "Просмотр", List.of(location,
                new ConnectionValue("readOnly", "true")));
            assertTrue(readOnly.checkConnection());
            assertTrue(readOnly.readOnly());
            assertThrows(SqlExecutionException.class,
                () -> readOnly.sql().execute("INSERT INTO people VALUES (1)", timeout));

            browser.close();
            assertTrue(readOnly.isClosed());
            assertThrows(SessionClosedException.class, readOnly::checkConnection);
        }

        Files.delete(path);
    }

    @Test
    void opensInMemoryAndRejectsInvalidOptions() {
        var factory = new SqliteAdapterFactory();
        var memory = new ConnectionValue("location", ":memory:");

        try (var connection = factory.connect(List.of(memory, new ConnectionValue("busyTimeoutMs", "0")))) {
            assertTrue(connection.checkConnection());
        }

        assertThrows(InvalidInputException.class, () -> factory.connect(List.of()));
        assertThrows(InvalidInputException.class,
            () -> factory.connect(List.of(memory, new ConnectionValue("busyTimeoutMs", "-1"))));
        assertThrows(InvalidInputException.class,
            () -> factory.connect(List.of(memory, new ConnectionValue("readOnly", "true"))));
    }

    @Test
    void readOnlyConnectionDoesNotCreateMissingDatabase() {
        var factory = new SqliteAdapterFactory();
        Path path = folder.resolve("missing.sqlite");

        assertThrows(ConnectionException.class, () -> factory.connect(List.of(
            new ConnectionValue("location", path.toString()), new ConnectionValue("readOnly", "true"))));
        assertFalse(Files.exists(path));
    }

    @Test
    void bindsParametersAndReportsChangedRows() {
        try (var browser = browser(); var connection = memory(browser)) {
            var service = connection.sql();
            var timeout = Duration.ofSeconds(30);
            try (var created = service.execute("CREATE TABLE items (label TEXT)", timeout)) {
                assertTrue(created.rowsAffected().isEmpty());
            }
            try (var inserted = service.execute("""
                WITH input(label) AS (VALUES (?))
                INSERT INTO items SELECT label FROM input
                """, timeout, "a;b")) {
                assertEquals(1L, inserted.rowsAffected().orElseThrow());
                assertTrue(inserted.fetch(1).complete());
            }
            assertThrows(InvalidInputException.class, () -> service.execute("SELECT ?", timeout));
            try (var queried = service.execute("SELECT label FROM items WHERE label = ?", timeout, "a;b")) {
                assertEquals("a;b", queried.fetch(1).rows().get(0).valueAt(0));
            }
        }
    }

    @Test
    void validatesStatementBoundariesBeforeExecutingSql() {
        try (var browser = browser(); var connection = memory(browser)) {
            var service = connection.sql();
            var timeout = Duration.ofSeconds(30);

            assertThrows(UnsupportedFeatureException.class,
                () -> service.execute("CREATE TABLE items (id INTEGER); VACUUM", timeout));
            assertThrows(UnsupportedFeatureException.class, () -> service.execute("BEGIN", timeout));
            try (var selected = service.execute("SELECT 'a;b' /* ; */ AS label; -- ;", timeout)) {
                assertEquals("a;b", selected.fetch(1).rows().get(0).valueAt(0));
            }
            try (var selected = service.execute("SELECT name FROM sqlite_schema WHERE name = 'items'", timeout)) {
                assertTrue(selected.fetch(1).rows().isEmpty());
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
    void timesOutRunningSqlAndKeepsTheConnectionUsable() {
        try (var browser = browser(); var connection = memory(browser)) {
            assertThrows(BusyTimeoutException.class, () -> {
                try (var cursor = connection.sql().execute("""
                    WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM seq WHERE n<1000000000)
                    SELECT sum(n) FROM seq
                    """, Duration.ofMillis(250))) {
                    cursor.fetch(1);
                }
            });
            assertEquals(BigDecimal.ONE, execute(connection, "SELECT 1").rows().get(0).valueAt(0));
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
        try (var browser = browser();
             var connection = browser.open("sqlite", "Работа", List.of(new ConnectionValue("location", path.toString()),
                 new ConnectionValue("busyTimeoutMs", "10000")));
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
