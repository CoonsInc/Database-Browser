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
import org.databasebrowser.core.application.sql.SqlOptions;
import org.databasebrowser.core.domain.connections.ConnectionValue;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.databasebrowser.core.domain.sql.Row;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.port.RowScope;
import org.databasebrowser.core.port.RowSource;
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
            assertEquals(ErrorCode.CANCELLED, assertThrows(CoreException.class,
                () -> service.execute(operation, "SELECT 1", SqlOptions.defaults(1), RUN)).code());
            assertEquals(ErrorCode.CONFLICT, assertThrows(CoreException.class,
                () -> service.execute(operation, "SELECT 1", SqlOptions.defaults(1), RUN)).code());
        }
    }

    @Test
    void cancelsADistinctFetchAndCanRetryFailedCursorClose() throws Exception {
        var adapter = new TestAdapter();
        var entered = new CountDownLatch(1);
        var closes = new AtomicInteger();
        adapter.executor = (sql, timeout, atomic, stop, parameters) -> TestAdapter.cursor(new RowSource() {
            private boolean first = true;

            @Override
            public RowScope scope() {
                return RowScope.REMAINING;
            }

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
                throw new CoreException(ErrorCode.CANCELLED, "cancelled");
            }

            @Override
            public void close() {
                if (closes.incrementAndGet() == 1) {
                    throw new CoreException(ErrorCode.SQL, "close failed");
                }
            }
        });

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
            assertEquals(ErrorCode.CANCELLED, assertInstanceOf(CoreException.class, failure).code());
            assertEquals(1, failure.getSuppressed().length);
            service.closeResult(result);
            service.closeResult(result);
            assertEquals(2, closes.get());
        } finally {
            worker.shutdownNow();
        }
    }

    @Test
    void shutdownCancelsActiveWorkBeforeWaitingForLateOpenAndRetriesFailures() throws Exception {
        var active = new TestAdapter();
        var late = new TestAdapter();
        var independent = new TestAdapter();
        var running = new CountDownLatch(1);
        var connecting = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var lateCloses = new AtomicInteger();
        var independentCloses = new AtomicInteger();
        active.executor = (sql, timeout, atomic, stop, parameters) -> {
            running.countDown();
            awaitCancellation(stop);
            throw new CoreException(ErrorCode.CANCELLED, "cancelled");
        };
        late.disconnect = () -> {
            if (lateCloses.incrementAndGet() == 1) {
                throw new CoreException(ErrorCode.CONNECTION, "retry close");
            }
        };
        independent.disconnect = independentCloses::incrementAndGet;

        var browser = TestAdapter.browser(values -> {
            if (values.isEmpty()) {
                return active;
            }
            if (values.get(0).value().equals("independent")) {
                return independent;
            }
            connecting.countDown();
            await(release);
            return late;
        });
        var worker = Executors.newFixedThreadPool(3);
        try {
            var sql = browser.open("test", "one", List.of()).sql();
            var op = sql.newOperationId();
            var query = worker.submit(() -> sql.execute(op, "SELECT 1", SqlOptions.defaults(1), RUN));
            await(running);
            browser.open("test", "independent", List.of(new ConnectionValue("kind", "independent")));

            var opening = worker.submit(() -> browser.open("test", "late", List.of(new ConnectionValue("kind", "late"))));
            await(connecting);
            var shutdown = worker.submit(browser::close);
            assertEquals(ErrorCode.CANCELLED, failure(query).code());
            release.countDown();

            assertEquals(ErrorCode.CLOSED, failure(opening).code());
            assertEquals(ErrorCode.CONNECTION, failure(shutdown).code());
            assertEquals(1, independentCloses.get());
            browser.close();
            assertEquals(2, lateCloses.get());
        } finally {
            release.countDown();
            worker.shutdownNow();
            browser.close();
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
