package org.databasebrowser.io.cache;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.databasebrowser.core.application.services.QueryResult;
import org.databasebrowser.core.domain.error.FileAccessException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.sql.Row;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.databasebrowser.core.port.ResultStorage;
import org.junit.jupiter.api.Test;

class QueryResultTest {
    @Test
    void interruptedDiskReadDoesNotInvalidateOtherPages() {
        try (var result = new QueryResult(numbers(new AtomicInteger()), 1, 0, TemporaryResultStorage::new)) {
            result.page(0);
            result.page(1);
            Thread.currentThread().interrupt();
            try {
                assertThrows(OperationCancelledException.class, () -> result.page(0));
            } finally {
                Thread.interrupted();
            }
            assertEquals(BigDecimal.ONE, result.page(1).rows().get(0).valueAt(0));
            try (var export = result.exportCursor()) {
                assertEquals(BigDecimal.ZERO, export.fetch(1).rows().get(0).valueAt(0));
                assertTrue(export.fetch(1).complete());
            }
        }
    }

    @Test
    void failedEvictionKeepsExistingPagesAndNeverAdvancesPastTheFailure() {
        var reads = new AtomicInteger();
        var full = new ResultStorage() {
            @Override
            public boolean contains(int index) { return false; }

            @Override
            public void write(int index, SqlBatch batch) { throw new FileAccessException("Нет места"); }

            @Override
            public SqlBatch read(int index) { return fail("Страница не записана"); }

            @Override
            public void close() {}
        };
        try (var result = new QueryResult(numbers(reads), 1, 300, () -> full)) {
            var first = result.page(0);
            assertThrows(FileAccessException.class, () -> result.page(1));
            assertSame(first, result.page(0));
            assertThrows(FileAccessException.class, () -> result.page(1));
            try (var export = result.exportCursor()) {
                assertFalse(export.fetch(1).complete());
                assertThrows(FileAccessException.class, () -> export.fetch(1));
            }
            assertEquals(2, reads.get());
        }
    }

    private static SqlCursor numbers(AtomicInteger reads) {
        return new SqlCursor() {
            @Override
            public List<String> columns() { return List.of("id"); }

            @Override
            public SqlBatch fetch(int size) {
                int n = reads.getAndIncrement();
                return new SqlBatch(List.of(new Row(List.of(BigDecimal.valueOf(n)))), n == 1);
            }

            @Override
            public void close() {}
        };
    }

    @Test
    void exportsTwiceAndReadsEvictedPagesWithoutReplayingSql() {
        var reads = new AtomicInteger();
        var storage = new AtomicInteger();
        var source = new SqlCursor() {
            @Override
            public List<String> columns() {
                return List.of("id", "name", "data", "missing");
            }

            @Override
            public SqlBatch fetch(int size) {
                int start = reads.getAndIncrement() * size;
                var rows = new ArrayList<Row>();
                for (int i = start; i < Math.min(start + size, 237); i++) {
                    rows.add(new Row(Arrays.asList(BigDecimal.valueOf(i), "строка " + i, new byte[]{(byte) i}, null)));
                }
                return new SqlBatch(rows, start + size >= 237);
            }

            @Override
            public void close() {}
        };
        try (var result = new QueryResult(source, 100, 40_000, () -> {
            storage.incrementAndGet();
            return new TemporaryResultStorage();
        })) {
            result.page(0);
            assertEquals(0, storage.get());
            result.page(1);
            assertEquals(1, storage.get());
            for (int pass = 0; pass < 2; pass++) {
                try (var cursor = result.exportCursor()) {
                    int i = 0;
                    SqlBatch batch;
                    do {
                        batch = cursor.fetch(17);
                        assertTrue(batch.rows().size() <= 17);
                        for (var row : batch.rows()) {
                            assertEquals(BigDecimal.valueOf(i), row.valueAt(0));
                            assertEquals("строка " + i, row.valueAt(1));
                            assertArrayEquals(new byte[]{(byte) i}, (byte[]) row.valueAt(2));
                            assertNull(row.valueAt(3));
                            i++;
                        }
                    } while (!batch.complete());
                    assertEquals(237, i);
                }
                assertEquals(37, result.page(2).rows().size());
                assertEquals(100, result.page(0).rows().size());
            }
            assertEquals(3, reads.get());
        }
    }
}
