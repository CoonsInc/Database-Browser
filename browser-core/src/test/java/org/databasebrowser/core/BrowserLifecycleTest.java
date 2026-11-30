package org.databasebrowser.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.databasebrowser.core.CoreUseCasesTest.FakeOptions;
import org.databasebrowser.core.application.session.SessionRegistry;
import org.databasebrowser.core.application.sql.SqlService;
import org.databasebrowser.core.domain.connection.Capabilities;
import org.databasebrowser.core.domain.connection.Opened;
import org.databasebrowser.core.domain.connection.Settings;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.databasebrowser.core.domain.id.OperationId;
import org.databasebrowser.core.domain.id.ResultId;
import org.databasebrowser.core.domain.id.SessionId;
import org.databasebrowser.core.domain.sql.CancelResult;
import org.databasebrowser.core.domain.sql.ExecutionMode;
import org.databasebrowser.core.domain.sql.SqlOptions;
import org.databasebrowser.core.domain.sql.SqlRequest;
import org.databasebrowser.core.domain.sql.TransactionPolicy;
import org.databasebrowser.core.domain.sql.result.RowBatch;
import org.databasebrowser.core.domain.sql.result.SqlExecution;
import org.junit.jupiter.api.Test;

class BrowserLifecycleTest {
    private static final Settings<FakeOptions> SETTINGS = CoreUseCasesTest.settings("review");

    @Test
    void runsAllCleanupHandlersOnceEvenIfOneFails() {
        var adapter = new CoreUseCasesTest.Fake();
        try (var sessions = new SessionRegistry(List.of(adapter))) {
            List<SessionId> cleaned = new ArrayList<>();
            sessions.onSessionClosed(id -> {
                assertFalse(adapter.live.contains(id));
                throw new CoreException(ErrorCode.INTERNAL, "Cleanup failed");
            });
            sessions.onSessionClosed(cleaned::add);

            SessionId id = sessions.connect(SETTINGS).id();
            assertCode(ErrorCode.INTERNAL, () -> sessions.disconnect(id));
            sessions.disconnect(id);

            assertEquals(List.of(id), cleaned);
            assertTrue(sessions.list().isEmpty());
        }
    }

    @Test
    void sqlServiceUsesRegistrySessionLifecycle() {
        var adapter = new CoreUseCasesTest.Fake();
        try (var sessions = new SessionRegistry(List.of(adapter))) {
            SessionId id = sessions.connect(SETTINGS).id();
            var sql = new SqlService.Factory(sessions).forSession(id);

            var result = sql.execute(request(sql)).result().orElseThrow();
            assertTrue(sql.fetchRows(result, 1).complete());

            sessions.disconnect(id);
            assertCode(ErrorCode.UNKNOWN_SESSION, () -> sql.fetchRows(result, 1));
            assertTrue(adapter.cursors.isEmpty());
        }
    }

    @Test
    void reservesCancellationBeforeCallingExecute() {
        CoreUseCasesTest.Fake adapter = new CoreUseCasesTest.Fake();
        try (var sessions = new SessionRegistry(List.of(adapter))) {
            SessionId session = sessions.connect(SETTINGS).id();
            var sql = new SqlService.Factory(sessions).forSession(session);
            SqlRequest request = request(sql);

            assertEquals(CancelResult.REQUESTED, sql.cancel(request.operationId()));
            assertCode(ErrorCode.CANCELLED, () -> sql.execute(request));
            assertEquals(CancelResult.NOT_ACTIVE, sql.cancel(request.operationId()));
            assertTrue(adapter.cursors.isEmpty());
        }
    }

    @Test
    void cancelsWhileLookingUpCapabilities() throws Exception {
        CountDownLatch checking = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        CoreUseCasesTest.Fake adapter = new CoreUseCasesTest.Fake() {
            @Override
            public Capabilities getCapabilities(SessionId session) {
                checking.countDown();
                await(resume);
                return super.getCapabilities(session);
            }
        };
        ExecutorService workers = Executors.newSingleThreadExecutor();
        try (var sessions = new SessionRegistry(List.of(adapter))) {
            try {
                SessionId session = sessions.connect(SETTINGS).id();
                var sql = new SqlService.Factory(sessions).forSession(session);
                SqlRequest request = request(sql);
                var execution = workers.submit(() -> sql.execute(request));
                await(checking);
                assertEquals(CancelResult.REQUESTED, sql.cancel(request.operationId()));
                resume.countDown();
                assertFutureCode(ErrorCode.CANCELLED, execution);
                assertTrue(adapter.cursors.isEmpty());
            } finally {
                resume.countDown();
            }
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void cancelsEachFetchByItsAdapterOperationAndCancelsOnDisconnect() throws Exception {
        var reads = new LinkedBlockingQueue<OperationId>();
        var cancellations = new LinkedBlockingQueue<OperationId>();
        CountDownLatch firstCancelled = new CountDownLatch(1);
        CountDownLatch secondCancelled = new CountDownLatch(1);
        CoreUseCasesTest.Fake adapter = new CoreUseCasesTest.Fake() {
            @Override
            public RowBatch fetchRows(SessionId session, ResultId result, OperationId operation,
                int size) {
                CountDownLatch cancelled = firstCancelled.getCount() > 0
                    ? firstCancelled : secondCancelled;
                reads.add(operation);
                await(cancelled);
                throw new CoreException(ErrorCode.CANCELLED, "Read cancelled");
            }

            @Override
            public CancelResult cancel(SessionId session, OperationId operation) {
                cancellations.add(operation);
                if (firstCancelled.getCount() > 0) {
                    firstCancelled.countDown();
                } else {
                    secondCancelled.countDown();
                }
                return CancelResult.REQUESTED;
            }
        };
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try (var sessions = new SessionRegistry(List.of(adapter))) {
            try {
                SessionId session = sessions.connect(SETTINGS).id();
                var sql = new SqlService.Factory(sessions).forSession(session);
                SqlRequest request = request(sql);
                ResultId result = sql.execute(request).result().orElseThrow();
                var first = workers.submit(() -> sql.fetchRows(result, 1));
                OperationId firstRead = reads.poll(5, TimeUnit.SECONDS);

                assertNotEquals(request.operationId(), firstRead);
                assertEquals(CancelResult.REQUESTED, sql.cancel(request.operationId()));
                assertEquals(firstRead, cancellations.poll(5, TimeUnit.SECONDS));
                assertFutureCode(ErrorCode.CANCELLED, first);
                assertEquals(CancelResult.NOT_ACTIVE, sql.cancel(request.operationId()));

                var second = workers.submit(() -> sql.fetchRows(result, 1));
                OperationId secondRead = reads.poll(5, TimeUnit.SECONDS);
                assertNotEquals(firstRead, secondRead);
                var disconnect = workers.submit(() -> sessions.disconnect(session));
                assertEquals(secondRead, cancellations.poll(5, TimeUnit.SECONDS));
                assertFutureCode(ErrorCode.CANCELLED, second);
                disconnect.get(5, TimeUnit.SECONDS);
                assertTrue(adapter.cursors.isEmpty());
            } finally {
                firstCancelled.countDown();
                secondCancelled.countDown();
            }
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void shutdownTracksLateConnectionsAndRetriesFailedCleanup() throws Exception {
        CountDownLatch opening = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        AtomicReference<SessionId> lateSession = new AtomicReference<>();
        AtomicBoolean firstCleanup = new AtomicBoolean(true);
        CoreUseCasesTest.Fake adapter = new CoreUseCasesTest.Fake() {
            @Override
            public Opened connect(FakeOptions settings) {
                Opened opened = super.connect(settings);
                if (settings.profile().equals("late")) {
                    lateSession.set(opened.id());
                    opening.countDown();
                    await(resume);
                }
                return opened;
            }

            @Override
            public void disconnect(SessionId session) {
                if (session.equals(lateSession.get()) && firstCleanup.getAndSet(false)) {
                    throw new CoreException(ErrorCode.CONNECTION, "Temporary close failure");
                }
                super.disconnect(session);
            }
        };
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try (var sessions = new SessionRegistry(List.of(adapter))) {
            try {
                SessionId established = sessions.connect(SETTINGS).id();
                var late = CoreUseCasesTest.settings("late");
                var connecting = workers.submit(() -> sessions.connect(late));
                await(opening);
                var shutdown = workers.submit(sessions::close);
                awaitShutdown(sessions, established);
                assertFalse(shutdown.isDone());
                resume.countDown();

                assertFutureCode(ErrorCode.CONFLICT, connecting);
                assertFutureCode(ErrorCode.CONNECTION, shutdown);
                assertEquals(Set.of(lateSession.get()), adapter.live);
                sessions.close();
                assertTrue(adapter.live.isEmpty());
            } finally {
                resume.countDown();
            }
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void shutdownCancelsActiveWorkBeforeWaitingForLateOpen() throws Exception {
        CountDownLatch opening = new CountDownLatch(1);
        CountDownLatch executing = new CountDownLatch(1);
        CountDownLatch sqlCancelled = new CountDownLatch(1);
        CoreUseCasesTest.Fake adapter = new CoreUseCasesTest.Fake() {
            @Override
            public Opened connect(FakeOptions settings) {
                if (settings.profile().equals("late")) {
                    opening.countDown();
                    await(sqlCancelled);
                }
                return super.connect(settings);
            }

            @Override
            public SqlExecution execute(SessionId session, SqlRequest request) {
                executing.countDown();
                await(sqlCancelled);
                throw new CoreException(ErrorCode.CANCELLED, "SQL cancelled");
            }

            @Override
            public CancelResult cancel(SessionId session, OperationId operation) {
                sqlCancelled.countDown();
                return CancelResult.REQUESTED;
            }
        };
        ExecutorService workers = Executors.newFixedThreadPool(3);
        try (var sessions = new SessionRegistry(List.of(adapter))) {
            try {
                SessionId established = sessions.connect(SETTINGS).id();
                var sql = new SqlService.Factory(sessions).forSession(established);
                var execution = workers.submit(() -> sql.execute(request(sql)));
                await(executing);
                var late = CoreUseCasesTest.settings("late");
                var connecting = workers.submit(() -> sessions.connect(late));
                await(opening);
                var shutdown = workers.submit(sessions::close);

                shutdown.get(5, TimeUnit.SECONDS);
                assertFutureCode(ErrorCode.CANCELLED, execution);
                assertFutureCode(ErrorCode.CONFLICT, connecting);
                assertTrue(adapter.live.isEmpty());
            } finally {
                sqlCancelled.countDown();
            }
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void canRetryFailedCursorCloseThroughSourceOrResult() {
        AtomicBoolean failClose = new AtomicBoolean();
        CoreUseCasesTest.Fake adapter = new CoreUseCasesTest.Fake() {
            @Override
            public void closeResult(SessionId session, ResultId result) {
                if (failClose.getAndSet(false)) {
                    throw new CoreException(ErrorCode.CONNECTION, "Temporary close failure");
                }
                super.closeResult(session, result);
            }
        };
        try (var sessions = new SessionRegistry(List.of(adapter))) {
            SessionId session = sessions.connect(SETTINGS).id();
            var sql = new SqlService.Factory(sessions).forSession(session);
            ResultId first = sql.execute(request(sql)).result().orElseThrow();
            var firstSource = sql.remainingRows(first);
            failClose.set(true);
            assertCode(ErrorCode.CONNECTION, firstSource::close);
            assertCode(ErrorCode.NOT_FOUND, () -> firstSource.fetch(1));
            assertTrue(adapter.cursors.containsKey(first));
            firstSource.close();

            ResultId second = sql.execute(request(sql)).result().orElseThrow();
            var secondSource = sql.remainingRows(second);
            failClose.set(true);
            assertCode(ErrorCode.CONNECTION, secondSource::close);
            sql.closeResult(second);
            secondSource.close();
            assertTrue(adapter.cursors.isEmpty());

            ResultId third = sql.execute(request(sql)).result().orElseThrow();
            var thirdSource = sql.remainingRows(third);
            sessions.disconnect(session);
            thirdSource.close();
        }
    }

    private static SqlRequest request(SqlService sql) {
        return new SqlRequest(sql.newOperationId(), "SELECT 1", List.of(),
            new SqlOptions(ExecutionMode.SINGLE_STATEMENT, TransactionPolicy.AUTOCOMMIT, 1,
                Duration.ofSeconds(5)));
    }

    private static void assertCode(ErrorCode code, Runnable action) {
        assertEquals(code, assertThrows(CoreException.class, action::run).code());
    }

    private static void assertFutureCode(ErrorCode code, Future<?> result) {
        var error = assertThrows(ExecutionException.class, () -> result.get(5, TimeUnit.SECONDS));
        assertEquals(code, ((CoreException) error.getCause()).code());
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS), "Timed out waiting for test worker");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private static void awaitShutdown(SessionRegistry sessions, SessionId established)
        throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            try {
                sessions.checkConnection(established);
            } catch (CoreException e) {
                assertEquals(ErrorCode.UNKNOWN_SESSION, e.code());
                return;
            }
            Thread.sleep(5);
        }
        throw new AssertionError("Shutdown did not block new work");
    }
}
