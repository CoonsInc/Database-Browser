package org.databasebrowser.core;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.databasebrowser.core.domain.error.AdapterFailureException;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.ConnectionException;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.error.SessionClosedException;
import org.databasebrowser.core.domain.error.SqlExecutionException;
import org.databasebrowser.core.domain.sql.Row;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.junit.jupiter.api.Test;

class BrowserLifecycleTest {
    @Test
    void closingWaitsForSqlAndRejectsQueuedSchemaReads() throws Exception {
        var adapter = new TestAdapter();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var reading = new CountDownLatch(1);
        var events = new ArrayList<String>();
        adapter.executor = (sql, timeout, parameters) -> {
            entered.countDown();
            await(release);
            events.add("query");
            return cursor(() -> events.add("cursor"));
        };
        adapter.disconnect = () -> events.add("adapter");

        var workers = Executors.newFixedThreadPool(3);
        try (var connections = TestAdapter.browser(values -> adapter);
             var database = connections.open("test", "one", List.of())) {
            var query = workers.submit(() -> database.sql().execute("SELECT 1", Duration.ofSeconds(1)));
            try {
                await(entered);
                var read = workers.submit(() -> {
                    reading.countDown();
                    return database.schema().readSchema();
                });
                await(reading);
                assertThrows(TimeoutException.class, () -> read.get(100, TimeUnit.MILLISECONDS));
                var close = workers.submit(database::close);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!database.isClosing() && System.nanoTime() < deadline) {
                    Thread.sleep(1);
                }
                assertTrue(database.isClosing());
                assertFalse(close.isDone());
                release.countDown();
                query.get(5, TimeUnit.SECONDS);
                close.get(5, TimeUnit.SECONDS);
                assertInstanceOf(SessionClosedException.class, failure(read));
                assertEquals(List.of("query", "cursor", "adapter"), events);
            } finally {
                release.countDown();
            }
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void retriesOnlyFailedCursorWhenAdapterAlreadyClosed() {
        var adapter = new TestAdapter();
        var attempts = new AtomicInteger();
        var disconnects = new AtomicInteger();
        adapter.executor = (sql, timeout, parameters) -> cursor(() -> {
            if (attempts.incrementAndGet() == 1) {
                throw new SqlExecutionException("close failed");
            }
        });
        adapter.disconnect = disconnects::incrementAndGet;
        try (var connections = TestAdapter.browser(values -> adapter)) {
            var database = connections.open("test", "one", List.of());
            database.sql().execute("SELECT 1", Duration.ofSeconds(1));
            assertThrows(SqlExecutionException.class, database::close);
            assertFalse(database.isClosed());
            assertThrows(SessionClosedException.class, database::readOnly);
            database.close();
            assertTrue(database.isClosed());
        }
        assertEquals(2, attempts.get());
        assertEquals(1, disconnects.get());
    }

    @Test
    void directCursorReadsAndCloseRespectSessionOwnership() {
        var adapter = new TestAdapter();
        var closes = new AtomicInteger();
        var source = cursor(closes::incrementAndGet);
        adapter.executor = (sql, timeout, parameters) -> source;
        try (var connections = TestAdapter.browser(values -> adapter)) {
            var database = connections.open("test", "one", List.of());
            var sql = database.sql();
            var first = sql.execute("SELECT 1", Duration.ofSeconds(1));
            var second = sql.execute("SELECT 2", Duration.ofSeconds(1));
            first.close();
            assertTrue(first.fetch(1).complete());
            assertEquals(1, closes.get());
            assertTrue(second.fetch(1).complete());
            assertEquals(2, closes.get());
            second.close();
            database.close();
            assertEquals(2, closes.get());
            assertThrows(SessionClosedException.class, () -> second.fetch(1));
        }
    }

    private static SqlCursor cursor(Runnable cleanup) {
        return new SqlCursor() {
            @Override
            public List<String> columns() {
                return List.of("value");
            }

            @Override
            public SqlBatch fetch(int size) {
                return new SqlBatch(List.of(), true);
            }

            @Override
            public void close() {
                cleanup.run();
            }
        };
    }

    @Test
    void honorsCancellationBeforeCallingExecute() {
        var adapter = new TestAdapter();
        adapter.executor = (sql, timeout, parameters) -> fail("Cancelled SQL reached adapter");
        try (var browser = TestAdapter.browser(values -> adapter);
             var session = browser.open("test", "one", List.of())) {
            var service = session.sql();
            Thread.currentThread().interrupt();
            try {
                assertThrows(OperationCancelledException.class,
                    () -> service.execute("SELECT 1", Duration.ofSeconds(30)));
            } finally {
                Thread.interrupted();
            }
        }
    }

    @Test
    void cancelsADistinctFetchAndCanRetryFailedCursorClose() throws Exception {
        var adapter = new TestAdapter();
        var entered = new CountDownLatch(1);
        var closes = new AtomicInteger();
        adapter.executor = (sql, timeout, parameters) -> new SqlCursor() {
            private boolean first = true;

            @Override
            public List<String> columns() {
                return List.of("value");
            }

            @Override
            public SqlBatch fetch(int size) {
                if (first) {
                    first = false;
                    return new SqlBatch(List.of(new Row(List.of(1))), false);
                }
                entered.countDown();
                awaitCancellation();
                throw new OperationCancelledException("cancelled");
            }

            @Override
            public void close() {
                if (closes.incrementAndGet() == 1) {
                    throw new SqlExecutionException("close failed");
                }
            }
        };

        var worker = Executors.newSingleThreadExecutor();
        try (var browser = TestAdapter.browser(values -> adapter);
             var session = browser.open("test", "one", List.of())) {
            var service = session.sql();
            var cursor = service.execute("SELECT 1", Duration.ofSeconds(30));
            assertFalse(cursor.fetch(1).complete());
            var running = new java.util.concurrent.atomic.AtomicReference<Thread>();
            var fetch = worker.submit(() -> {
                running.set(Thread.currentThread());
                return cursor.fetch(1);
            });
            await(entered);
            running.get().interrupt();
            var failure = assertThrows(ExecutionException.class, () -> fetch.get(5, TimeUnit.SECONDS)).getCause();
            assertInstanceOf(OperationCancelledException.class, failure);
            assertEquals(1, failure.getSuppressed().length);
            cursor.close();
            assertEquals(2, closes.get());
        } finally {
            worker.shutdownNow();
        }
    }

    @Test
    void requiresClosingTheCurrentConnectionBeforeOpeningAnother() {
        var opens = new AtomicInteger();
        var closes = new AtomicInteger();
        try (var connections = TestAdapter.browser(values -> {
            opens.incrementAndGet();
            var adapter = new TestAdapter();
            adapter.disconnect = closes::incrementAndGet;
            return adapter;
        })) {
            var first = connections.open("test", "one", List.of());
            assertThrows(ConflictException.class,
                () -> connections.open("test", "two", List.of()));
            assertEquals(1, opens.get());

            first.close();
            try (var second = connections.open("test", "two", List.of())) {
                assertEquals(1, closes.get());
                assertThrows(SessionClosedException.class,
                    () -> first.sql().execute("SELECT 1", Duration.ofSeconds(30)));
                assertEquals("two", second.displayName());
            }
            assertEquals(2, closes.get());
        }
    }

    @Test
    void retriesFailedConnectionCloseAfterInterruptingWork() throws Exception {
        var adapter = new TestAdapter();
        var running = new CountDownLatch(1);
        var closes = new AtomicInteger();
        adapter.executor = (sql, timeout, parameters) -> {
            running.countDown();
            awaitCancellation();
            throw new OperationCancelledException("cancelled");
        };
        adapter.disconnect = () -> {
            if (closes.incrementAndGet() == 1) {
                throw new ConnectionException("retry close");
            }
        };

        var worker = Executors.newSingleThreadExecutor();
        try (var connections = TestAdapter.browser(values -> adapter)) {
            var sql = connections.open("test", "one", List.of()).sql();
            var active = new java.util.concurrent.atomic.AtomicReference<Thread>();
            var query = worker.submit(() -> {
                active.set(Thread.currentThread());
                return sql.execute("SELECT 1", Duration.ofSeconds(30));
            });
            await(running);
            active.get().interrupt();

            assertThrows(ConnectionException.class, connections::close);
            assertInstanceOf(OperationCancelledException.class, failure(query));
            assertThrows(SessionClosedException.class,
                () -> connections.open("test", "two", List.of()));
            connections.close();
            assertEquals(2, closes.get());
        } finally {
            worker.shutdownNow();
        }
    }

    private static CoreException failure(java.util.concurrent.Future<?> future) {
        return assertInstanceOf(CoreException.class,
            assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS)).getCause());
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            fail(e);
        }
    }

    private static void awaitCancellation() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!Thread.currentThread().isInterrupted() && System.nanoTime() < deadline) {
            java.util.concurrent.locks.LockSupport.parkNanos(100_000);
        }
        assertTrue(Thread.currentThread().isInterrupted());
    }

    @Test
    void unexpectedSqlFailureRetainsTheOriginalCause() {
        var adapter = new TestAdapter();
        var original = new IllegalStateException("driver");
        adapter.executor = (sql, timeout, parameters) -> { throw original; };
        try (var connections = TestAdapter.browser(values -> adapter);
             var session = connections.open("test", "one", List.of())) {
            var failure = assertThrows(AdapterFailureException.class,
                () -> session.sql().execute("SELECT 1", Duration.ofSeconds(1)));
            assertSame(original, failure.getCause());
        }
    }
}
