package org.databasebrowser.io.cache;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.databasebrowser.core.application.services.QueryResult;
import org.databasebrowser.core.domain.sql.Row;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.junit.jupiter.api.Test;

class QueryResultTest {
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
