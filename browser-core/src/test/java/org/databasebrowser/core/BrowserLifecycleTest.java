package org.databasebrowser.core;

import static org.databasebrowser.core.TestAdapter.RUN;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.ConnectionException;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.error.ResourceNotFoundException;
import org.databasebrowser.core.domain.error.SessionClosedException;
import org.databasebrowser.core.domain.error.SqlExecutionException;
import org.databasebrowser.core.domain.sql.Row;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.databasebrowser.core.domain.sql.SqlOptions;
import org.junit.jupiter.api.Test;

class BrowserLifecycleTest {
    @Test
    void reservesCancellationBeforeCallingExecute() {
        var adapter = new TestAdapter();
        adapter.executor = (sql, timeout, atomic, stop, parameters) -> fail("Cancelled SQL reached adapter");
        try (var browser = TestAdapter.browser(values -> adapter);
             var session = browser.open("test", "one", List.of())) {
            var service = session.sql();
            var operation = service.newOperationId();

            assertTrue(service.cancel(operation));
            assertThrows(OperationCancelledException.class,
                () -> service.execute(operation, "SELECT 1", SqlOptions.defaults(1), RUN));
            assertThrows(ConflictException.class,
                () -> service.execute(operation, "SELECT 1", SqlOptions.defaults(1), RUN));
        }
    }

    @Test
    void cancelsADistinctFetchAndCanRetryFailedCursorClose() throws Exception {
        var adapter = new TestAdapter();
        var entered = new CountDownLatch(1);
        var closes = new AtomicInteger();
        adapter.executor = (sql, timeout, atomic, stop, parameters) -> new SqlCursor() {
            private boolean first = true;

            @Override
            public List<String> columns() {
                return List.of("value");
            }

            @Override
            public SqlBatch fetch(int size, BooleanSupplier cancelled) {
                if (first) {
                    first = false;
                    return new SqlBatch(List.of(new Row(List.of(1))), false);
                }
                entered.countDown();
                awaitCancellation(cancelled);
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
            var operation = service.newOperationId();
            var result = service.execute(operation, "SELECT 1", SqlOptions.defaults(1), RUN).resultId().orElseThrow();
            var fetch = worker.submit(() -> service.fetchRows(result, 1, RUN));
            await(entered);
            assertTrue(service.cancel(operation));
            var failure = assertThrows(ExecutionException.class, () -> fetch.get(5, TimeUnit.SECONDS)).getCause();
            assertInstanceOf(OperationCancelledException.class, failure);
            assertEquals(1, failure.getSuppressed().length);
            service.closeResult(result);
            service.closeResult(result);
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
            var operation = first.sql().newOperationId();
            assertThrows(ConflictException.class,
                () -> connections.open("test", "two", List.of()));
            assertEquals(1, opens.get());

            first.close();
            try (var second = connections.open("test", "two", List.of())) {
                assertEquals(1, closes.get());
                assertThrows(SessionClosedException.class,
                    () -> first.sql().cancel(operation));
                assertThrows(ResourceNotFoundException.class,
                    () -> second.sql().cancel(operation));
            }
            assertEquals(2, closes.get());
        }
    }

    @Test
    void shutdownCancelsActiveWorkAndRetriesFailedConnectionClose() throws Exception {
        var adapter = new TestAdapter();
        var running = new CountDownLatch(1);
        var closes = new AtomicInteger();
        adapter.executor = (sql, timeout, atomic, stop, parameters) -> {
            running.countDown();
            awaitCancellation(stop);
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
            var op = sql.newOperationId();
            var query = worker.submit(() -> sql.execute(op, "SELECT 1", SqlOptions.defaults(1), RUN));
            await(running);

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

    private static void awaitCancellation(BooleanSupplier cancelled) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!cancelled.getAsBoolean() && System.nanoTime() < deadline) {
            java.util.concurrent.locks.LockSupport.parkNanos(100_000);
        }
        assertTrue(cancelled.getAsBoolean());
    }
}
