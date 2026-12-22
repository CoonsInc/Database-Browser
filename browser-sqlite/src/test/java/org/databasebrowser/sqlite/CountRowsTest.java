package org.databasebrowser.sqlite;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.databasebrowser.core.application.DatabaseServices;
import org.databasebrowser.core.application.services.ConnectionService;
import org.databasebrowser.core.domain.connections.ConnectionValue;
import org.databasebrowser.core.domain.error.BusyTimeoutException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.error.SqlExecutionException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

@Timeout(15)
class CountRowsTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final String LONG_QUERY = """
        WITH RECURSIVE seq(x) AS (SELECT 1 UNION ALL SELECT x+1 FROM seq WHERE x<1000000000)
        SELECT x FROM seq
        """;
    private final ConnectionService browser = new ConnectionService(Map.of("sqlite", new SqliteAdapterFactory()), (p,s) -> {});
    @TempDir Path folder;
    private DatabaseServices session;

    @BeforeEach
    void open() {
        session = browser.open("sqlite", "test",
            List.of(new ConnectionValue("location", folder.resolve("основа #1.sqlite").toString())));
        sql("CREATE TABLE t(x)");
        sql("INSERT INTO t VALUES (1),(1),(2),(3),(4)");
    }

    @AfterEach
    void close() {
        browser.close();
    }

    private void sql(String command, Object... args) {
        try (var cursor = session.sql().execute(command, TIMEOUT, args)) {
            assertTrue(cursor.columns().isEmpty());
        }
    }

    private long count(String sql) {
        return session.sql().countRows(sql, TIMEOUT);
    }

    @Test
    void countsResultOfOneSelectionWithoutAdvancingPages() {
        String select = "/* ; */ SELECT x FROM t ORDER BY x; -- ;";
        try (var result = session.sql().executePaged(select, TIMEOUT, 2)) {
            assertEquals(2, result.page(0).rows().size());
            assertTrue(result.totalRows().isEmpty());
            assertEquals(5, count(select));
            assertEquals(0, count("SELECT * FROM t WHERE 0"));
            assertEquals(2, count("SELECT DISTINCT x FROM t ORDER BY x LIMIT 2 OFFSET 1"));
            assertEquals(4, count("WITH c(x) AS (SELECT x FROM t) SELECT x FROM c GROUP BY x"));
            assertEquals(4, count("SELECT x FROM t UNION SELECT x FROM t"));
            assertEquals(7, count("SELECT a.x FROM t a JOIN t b USING(x)"));
            assertEquals(1, count("SELECT ';' -- comment"));
            assertEquals("2", result.page(1).rows().getFirst().valueAt(0).toString());
            assertTrue(result.page(2).complete());
            assertEquals(5, result.totalRows().orElseThrow());
            result.page(0);
            assertEquals(5, result.totalRows().orElseThrow());
        }
    }

    @Test
    void neverReplaysWritesOrScripts() {
        for (String command : List.of("DELETE FROM t RETURNING x", "INSERT INTO t VALUES (1) RETURNING x",
            "WITH c AS (SELECT 1) UPDATE t SET x=5 RETURNING x", "SELECT 1; DELETE FROM t", "PRAGMA user_version",
            "EXPLAIN SELECT x FROM t", "SELECT * FROM t WHERE x=?")) {
            assertThrows(UnsupportedFeatureException.class, () -> count(command), command);
        }
        assertEquals(5, count("SELECT * FROM t WHERE x<5"));
    }

    @Test
    void refreshesFilesAndHandlesQuotedAttachmentNames() {
        String alias = "\"other data\"";
        for (int i = 1; i <= 2; i++) {
            sql("ATTACH ? AS " + alias, folder.resolve("файл ' " + i + ".db").toString());
            sql("CREATE TABLE " + alias + ".items(id)");
            sql("INSERT INTO " + alias + ".items SELECT x FROM main.t LIMIT " + i);
            assertEquals(i, count("SELECT * FROM " + alias + ".items"));
            sql("DETACH " + alias);
            assertThrows(SqlExecutionException.class, () -> count("SELECT * FROM " + alias + ".items"));
        }
    }

    @Test
    void localObjectsCannotSilentlyResolveToMain() {
        sql("CREATE TEMP TABLE t(x)");
        assertThrows(UnsupportedFeatureException.class, () -> count("SELECT * FROM t"));
        assertThrows(UnsupportedFeatureException.class, () -> count("SELECT * FROM temp.t"));
        assertEquals(5, count("SELECT * FROM main.t"));
        assertEquals(5, count("SELECT t.x FROM main.t AS t"));
        assertEquals(1, count("SELECT 't' AS t"));
        session.close();
        session = browser.open("sqlite", "memory", List.of(new ConnectionValue("location", ":memory:")));
        assertThrows(UnsupportedFeatureException.class, () -> count("SELECT 1"));
    }

    @Test
    void failureAndTimeoutLeaveCursorAndReaderUsable() {
        try (var cursor = session.sql().execute("SELECT x FROM t", TIMEOUT)) {
            assertThrows(SqlExecutionException.class, () -> count("SELECT absent FROM t"));
            assertThrows(BusyTimeoutException.class, () -> session.sql().countRows(LONG_QUERY, Duration.ofMillis(35)));
            assertEquals(5, cursor.fetch(10).rows().size());
            assertEquals(5, count("SELECT * FROM t"));
        }
    }

    @Test
    void canFetchAndCancelWhileCounting() throws Exception {
        try (var worker = Executors.newSingleThreadExecutor();
             var cursor = session.sql().execute("SELECT x FROM t", TIMEOUT)) {
            var ready = new SynchronousQueue<Thread>();
            var counting = worker.submit(() -> {
                ready.put(Thread.currentThread());
                return count(LONG_QUERY);
            });
            var thread = ready.poll(2, TimeUnit.SECONDS);
            assertNotNull(thread);
            assertThrows(TimeoutException.class, () -> counting.get(150, TimeUnit.MILLISECONDS));
            assertEquals(2, cursor.fetch(2).rows().size());
            assertFalse(counting.isDone());
            thread.interrupt();
            var failure = assertThrows(ExecutionException.class, () -> counting.get(2, TimeUnit.SECONDS));
            assertInstanceOf(OperationCancelledException.class, failure.getCause());
            assertEquals(3, cursor.fetch(3).rows().size());
            assertEquals(5, count("SELECT x FROM t"));
        }
    }

    @Test
    void closingSessionStopsActiveCount() throws Exception {
        try (var worker = Executors.newSingleThreadExecutor()) {
            var counting = worker.submit(() -> count(LONG_QUERY));
            assertThrows(TimeoutException.class, () -> counting.get(150, TimeUnit.MILLISECONDS));
            session.close();
            var failure = assertThrows(ExecutionException.class, () -> counting.get(2, TimeUnit.SECONDS));
            assertInstanceOf(OperationCancelledException.class, failure.getCause());
        }
    }

    @Test
    void exactCountFollowsOriginalCursorEvenWhenExportFinishesAfterNewWrite() throws Exception {
        try (var pragma = session.sql().execute("PRAGMA journal_mode=WAL", TIMEOUT)) {
            assertEquals("wal", pragma.fetch(1).rows().getFirst().valueAt(0));
        }
        String query = "SELECT * FROM t";
        try (var result = session.sql().executePaged(query, TIMEOUT, 2);
             var writer = new ConnectionService(Map.of("sqlite", new SqliteAdapterFactory()), (p,s) -> {})) {
            result.page(0);
            var other = writer.open("sqlite", "writer",
                List.of(new ConnectionValue("location", folder.resolve("основа #1.sqlite").toString())));
            try (var cursor = other.sql().execute("INSERT INTO t VALUES(6)", TIMEOUT)) {
                assertTrue(cursor.columns().isEmpty());
            }
            assertEquals(6, count(query));
            try (var export = result.exportCursor()) {
                while (!export.fetch(1).complete()) {
                    // Экспорт дочитывает исходный результат, включая закешированные страницы.
                }
            }
            assertEquals(5, result.totalRows().orElseThrow());
            assertEquals(6, count(query));
            assertEquals(5, result.totalRows().orElseThrow());
        }
    }

    @Test
    void exactCountIncludesEmptyResults() {
        try (var result = session.sql().executePaged("SELECT * FROM t WHERE 0", TIMEOUT, 2)) {
            assertTrue(result.page(0).complete());
            assertEquals(0, result.totalRows().orElseThrow());
        }
    }

    @Test
    void scalarPortIsReadOnlyAndKeepsLongValues() {
        var params = List.of(new ConnectionValue("location", folder.resolve("основа #1.sqlite").toString()),
            new ConnectionValue("readOnly", "true"));
        try (var adapter = new SqliteAdapterFactory().connect(params)) {
            var executor = adapter.sql();
            assertEquals(1, executor.prepareReadOnlyScalar(
                "SELECT query_only FROM pragma_query_only", TIMEOUT).getAsLong());
            assertEquals(4_000_000_000L, executor.prepareReadOnlyScalar("SELECT 4000000000", TIMEOUT).getAsLong());
            assertThrows(UnsupportedFeatureException.class,
                () -> executor.prepareReadOnlyScalar("DELETE FROM t RETURNING x", TIMEOUT));
        }
    }
}
