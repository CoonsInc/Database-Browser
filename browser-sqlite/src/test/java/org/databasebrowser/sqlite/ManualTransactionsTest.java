package org.databasebrowser.sqlite;

import static org.databasebrowser.core.domain.sql.TransactionState.*;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.databasebrowser.core.application.DatabaseServices;
import org.databasebrowser.core.application.services.ConnectionService;
import org.databasebrowser.core.application.services.TransactionService;
import org.databasebrowser.core.domain.connections.ConnectionValue;
import org.databasebrowser.core.domain.error.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

@Timeout(15)
class ManualTransactionsTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    @TempDir Path folder;
    private DatabaseServices db;
    private TransactionService tx;

    private DatabaseServices open(boolean readOnly) {
        var browser = new ConnectionService(Map.of("sqlite", new SqliteAdapterFactory()), (p, s) -> {});
        return browser.open("sqlite", "test", List.of(
            new ConnectionValue("location", folder.resolve("test.sqlite").toString()),
            new ConnectionValue("readOnly", Boolean.toString(readOnly))));
    }

    @BeforeEach
    void setup() {
        db = open(false);
        tx = db.transactions();
        sql("CREATE TABLE t(id INTEGER PRIMARY KEY)");
        assertTrue(tx.isAutoCommit());
        tx.setAutoCommit(false);
    }

    @AfterEach
    void close() {
        db.close();
    }

    private void sql(String sql) {
        try (var cursor = db.sql().execute(sql, TIMEOUT)) {
            while (!cursor.fetch(10).complete()) {
                // Дочитать результат.
            }
        }
    }

    private long count(DatabaseServices session) {
        try (var cursor = session.sql().execute("SELECT count(*) FROM t", TIMEOUT)) {
            return ((Number) cursor.fetch(1).rows().getFirst().valueAt(0)).longValue();
        }
    }

    @Test
    void lazyBeginAndVisibility() {
        try (var other = open(true)) {
            assertThrows(UnsupportedFeatureException.class, () -> other.transactions().setAutoCommit(false));
            assertEquals(0, count(db));
            sql("SELECT 1; VALUES (2)");
            sql("EXPLAIN DELETE FROM t");
            assertEquals(MANUAL_IDLE, tx.state());
            assertThrows(ConflictException.class, tx::commit);
            assertThrows(ConflictException.class, tx::rollback);
            sql("WITH a AS (VALUES (1)) INSERT INTO t SELECT * FROM a");
            assertTrue(tx.isInTransaction());
            tx.setAutoCommit(false);
            assertThrows(ConflictException.class, () -> tx.setAutoCommit(true));
            assertThrows(ConflictException.class, () -> db.sql().countRows("SELECT * FROM t", TIMEOUT));
            assertEquals(1, count(db));
            assertEquals(0, count(other));
            tx.commit();
            assertEquals(MANUAL_IDLE, tx.state());
            assertEquals(1, count(other));
            sql("UPDATE t SET id=2");
            sql("DELETE FROM t");
            sql("REPLACE INTO t VALUES (3),(4)");
            tx.rollback();
            assertEquals(1, db.sql().countRows("SELECT * FROM t WHERE id=1", TIMEOUT));
            tx.setAutoCommit(true);
            sql("DELETE FROM t");
            assertEquals(0, count(other));
        }
    }

    @Test
    void protectsEarlierOperationsAndDetectsEngineRollback() {
        assertThrows(SqlExecutionException.class, () -> sql("INSERT INTO missing VALUES (1)"));
        assertEquals(MANUAL_IDLE, tx.state());
        sql("SELECT 1; INSERT INTO t VALUES (1); INSERT INTO t VALUES (2)");
        assertThrows(SqlExecutionException.class, () -> sql("INSERT OR FAIL INTO t VALUES (3),(1)"));
        assertThrows(SqlExecutionException.class, () -> sql("DELETE FROM t; INSERT INTO missing VALUES (3)"));
        assertEquals(2, count(db));
        var error = assertThrows(SqlExecutionException.class, () -> sql("INSERT OR ROLLBACK INTO t VALUES (1)"));
        assertTrue(error.getMessage().contains("всю транзакцию"));
        assertNotNull(error.getCause());
        assertEquals(MANUAL_IDLE, tx.state());
        assertEquals(0, count(db));
    }

    @Test
    void guardsSchemaAndConnectionCommands() {
        sql("CREATE TABLE x(id)");
        var draft = db.schema().prepareDropTable("main", "x");
        for (String command : List.of("BEGIN", "COMMIT", "ROLLBACK", "SAVEPOINT a", "PRAGMA user_version",
                "VACUUM", "ATTACH ':memory:' AS b", "INSERT INTO t VALUES (1); DROP TABLE x")) {
            assertThrows(UnsupportedFeatureException.class, () -> sql(command));
        }
        assertEquals(MANUAL_IDLE, tx.state());
        sql("INSERT INTO t VALUES (1)");
        assertThrows(UnsupportedFeatureException.class, () -> sql("DROP TABLE x"));
        assertThrows(ConflictException.class, () -> db.schema().applyChange(draft));
        tx.rollback();
        sql("SELECT * FROM x");
    }

    @Test
    void closesReturningBeforeCommitAndReportsDisconnectRollback() {
        try (var result = db.sql().executePaged("INSERT INTO t VALUES (1),(2),(3) RETURNING id", TIMEOUT, 1)) {
            assertFalse(result.page(0).complete());
            tx.commit();
        }
        sql("DELETE FROM t");
        assertTrue(db.closeWithReport().rolledBack());
        try (var other = open(true)) {
            assertEquals(3, count(other));
        }
    }

    @Test
    void failedCommitPreservesControl() {
        sql("CREATE TABLE child(id REFERENCES t(id) DEFERRABLE INITIALLY DEFERRED)");
        sql("INSERT INTO child VALUES (1)");
        var error = assertThrows(ChangeOutcomeUnknownException.class, tx::commit);
        assertNotNull(error.getCause());
        assertEquals(MANUAL_ACTIVE, tx.state());
        sql("INSERT INTO t VALUES (1)");
        tx.commit();
        assertEquals(MANUAL_IDLE, tx.state());
    }

    @Test
    void scriptTimeoutDoesNotCommitOrLoseEarlierWork() {
        sql("INSERT INTO t VALUES (1)");
        var script = """
            INSERT INTO t VALUES (2);
            WITH RECURSIVE n(i) AS (VALUES(0) UNION ALL SELECT i+1 FROM n)
            SELECT sum(i) FROM n
            """;
        assertThrows(BusyTimeoutException.class, () -> db.sql().execute(script, Duration.ofMillis(50)));
        assertTrue(tx.isInTransaction());
        assertEquals(1, count(db));
        tx.rollback();
        assertEquals(0, count(db));
    }

    @Test
    void interruptedReturningRollsBackOnlyTheWrite() {
        sql("INSERT INTO t VALUES (1)");
        try (var cursor = db.sql().execute("INSERT INTO t VALUES (2),(3) RETURNING id", TIMEOUT)) {
            Thread.currentThread().interrupt();
            try {
                assertThrows(OperationCancelledException.class, () -> cursor.fetch(1));
            } finally {
                Thread.interrupted();
            }
        }
        assertEquals(1, count(db));
        tx.commit();
    }
}
