package org.databasebrowser.sqlite;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.databasebrowser.core.application.DatabaseServices;
import org.databasebrowser.core.application.services.ConnectionService;
import org.databasebrowser.core.domain.connections.ConnectionParam;
import org.databasebrowser.core.domain.connections.ConnectionValue;
import org.databasebrowser.core.domain.error.ConnectionException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.SessionClosedException;
import org.databasebrowser.core.domain.error.SqlExecutionException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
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

            assertThrows(InvalidInputException.class,
                () -> service.execute("CREATE TABLE items (id INTEGER); SELECT 1", timeout));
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

    private static ConnectionService browser() {
        return new ConnectionService(Map.of(SqliteAdapterFactory.ID, new SqliteAdapterFactory()), (path, text) -> {});
    }

    private static DatabaseServices memory(ConnectionService browser) {
        return browser.open("sqlite", "Память", List.of(new ConnectionValue("location", ":memory:")));
    }
}
