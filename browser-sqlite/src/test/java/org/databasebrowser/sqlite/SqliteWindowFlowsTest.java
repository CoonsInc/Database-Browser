package org.databasebrowser.sqlite;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.databasebrowser.core.application.session.BrowserSessions;
import org.databasebrowser.core.application.session.SessionUseCases;
import org.databasebrowser.core.application.sql.SqlOptions;
import org.databasebrowser.core.domain.columns.DefaultValue;
import org.databasebrowser.core.domain.columns.GeneratedValue;
import org.databasebrowser.core.domain.connections.ConnectionParam;
import org.databasebrowser.core.domain.connections.ConnectionValue;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SqliteWindowFlowsTest {
    private static final BooleanSupplier RUN = () -> false;

    @TempDir
    Path folder;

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
            assertTrue(readOnly.description().startsWith("SQLite"));
            assertFalse(readOnly.schema().canCreateTable());
            assertEquals(BigDecimal.valueOf(8), execute(readOnly, "SELECT id FROM people").rows().get(0).valueAt(0));
            assertEquals(ErrorCode.SQL,
                assertThrows(CoreException.class, () -> execute(readOnly, "DELETE FROM people")).code());

            browser.close();
            assertEquals(ErrorCode.CLOSED,
                assertThrows(CoreException.class, () -> execute(readOnly, "SELECT 1")).code());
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
            execute(connection, "CREATE INDEX item_key ON items (lower(source) COLLATE NOCASE DESC) WHERE source IS NOT NULL");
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

            String ddl = connection.schema().previewDdl().sql();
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
            var result = service.execute(service.newOperationId(), """
                WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM seq WHERE n<250)
                SELECT n AS same, 2 AS same, NULL AS missing, X'ff00' AS binary FROM seq
                """, SqlOptions.defaults(100), RUN);
            var first = result.firstBatch();
            var id = result.resultId().orElseThrow();

            assertEquals(List.of("same", "same", "missing", "binary"), result.columns());
            assertEquals(100, first.rows().size());
            assertFalse(first.complete());
            assertEquals(BigDecimal.ONE, first.rows().get(0).valueAt(0));
            assertEquals(BigDecimal.valueOf(2), first.rows().get(0).valueAt(1));
            assertNull(first.rows().get(0).valueAt(2));
            assertArrayEquals(new byte[] {(byte) 255, 0}, (byte[]) first.rows().get(0).valueAt(3));

            var next = service.fetchRows(id, 100, RUN);
            assertEquals(BigDecimal.valueOf(101), next.rows().get(0).valueAt(0));
            assertFalse(next.complete());
            var last = service.fetchRows(id, 100, RUN);
            assertEquals(50, last.rows().size());
            assertTrue(last.complete());
            assertEquals(BigDecimal.valueOf(250), last.rows().get(49).valueAt(0));
        }
    }

    @Test
    void keepsIndependentResultsAndTransfersOnlyTheUnreadRows() {
        try (var browser = browser(); var connection = memory(browser); var other = memory(browser)) {
            var service = connection.sql();
            var first = service.execute(service.newOperationId(), "SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3",
                SqlOptions.defaults(1), RUN).resultId().orElseThrow();
            var second = service.execute(service.newOperationId(), "SELECT 4 UNION ALL SELECT 5",
                SqlOptions.defaults(1), RUN).resultId().orElseThrow();

            assertEquals(ErrorCode.WRONG_SESSION,
                assertThrows(CoreException.class, () -> other.sql().fetchRows(first, 1, RUN)).code());
            try (var source = service.remainingRows(first)) {
                assertEquals(ErrorCode.CONFLICT,
                    assertThrows(CoreException.class, () -> service.fetchRows(first, 1, RUN)).code());
                assertEquals(BigDecimal.valueOf(5), service.fetchRows(second, 1, RUN).rows().get(0).valueAt(0));
                var remaining = source.fetch(10, RUN);
                assertTrue(remaining.complete());
                assertEquals(List.of(BigDecimal.valueOf(2), BigDecimal.valueOf(3)),
                    remaining.rows().stream().map(row -> row.valueAt(0)).toList());
            }
        }
    }

    @Test
    void cancelsRunningSqlAndStartsTheNextQueryNormally() throws Exception {
        var worker = Executors.newSingleThreadExecutor();
        try (var browser = browser(); var connection = memory(browser)) {
            var cancel = new AtomicBoolean();
            var nativeSteps = new AtomicInteger();
            var running = new CountDownLatch(1);
            var service = connection.sql();
            var operation = service.newOperationId();
            var active = worker.submit(() -> service.execute(operation, """
                WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM seq WHERE n<1000000000)
                SELECT sum(n) FROM seq
                """, SqlOptions.defaults(100), () -> {
                    if (nativeSteps.incrementAndGet() == 5) {
                        running.countDown();
                    }
                    return cancel.get();
                }));
            try {
                assertTrue(running.await(5, TimeUnit.SECONDS));
                cancel.set(true);
                var result = assertThrows(ExecutionException.class, () -> active.get(5, TimeUnit.SECONDS));
                assertEquals(ErrorCode.CANCELLED, assertInstanceOf(CoreException.class, result.getCause()).code());
            } finally {
                cancel.set(true);
            }
            assertEquals(BigDecimal.ONE, execute(connection, "SELECT 1").rows().get(0).valueAt(0));
        } finally {
            worker.shutdownNow();
        }
    }

    @Test
    void rejectsScriptsAndExplainsWithoutRunningTheCommand() {
        try (var browser = browser(); var connection = memory(browser)) {
            assertEquals(ErrorCode.INVALID_INPUT, assertThrows(CoreException.class,
                () -> execute(connection, "CREATE TABLE first (x); CREATE TABLE second (x)")).code());
            assertTrue(connection.schema().readSchema().schemas().get(0).tables().isEmpty());

            execute(connection, "CREATE TABLE items (id INTEGER PRIMARY KEY)");
            execute(connection, "INSERT INTO items VALUES (1)");
            var service = connection.sql();
            var plan = service.explain(service.newOperationId(), "DELETE FROM items WHERE id = ?",
                Duration.ofSeconds(2), false, RUN, 1);
            assertTrue(plan.stream().anyMatch(node -> node.raw().contains("items")));
            assertEquals(BigDecimal.ONE, execute(connection, "SELECT count(*) FROM items").rows().get(0).valueAt(0));

            assertEquals(ErrorCode.UNSUPPORTED, assertThrows(CoreException.class,
                () -> service.explain(service.newOperationId(), "PRAGMA user_version=9", Duration.ofSeconds(2), false, RUN)).code());
            assertEquals(BigDecimal.ZERO, execute(connection, "PRAGMA user_version").rows().get(0).valueAt(0));
        }
    }

    private static BrowserSessions browser() {
        return new BrowserSessions(Map.of(SqliteAdapterFactory.ID, new SqliteAdapterFactory()), (path, text) -> {});
    }

    private static SessionUseCases memory(BrowserSessions browser) {
        return browser.open("sqlite", "Память", List.of(new ConnectionValue("location", ":memory:")));
    }

    private static SqlBatch execute(SessionUseCases connection, String sql) {
        var service = connection.sql();
        return service.execute(service.newOperationId(), sql, SqlOptions.defaults(100), RUN).firstBatch();
    }
}
