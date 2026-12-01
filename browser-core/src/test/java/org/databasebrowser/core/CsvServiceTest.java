package org.databasebrowser.core;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.databasebrowser.core.application.CsvService;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.databasebrowser.core.domain.sql.Row;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.port.CsvOptions;
import org.databasebrowser.core.port.RowScope;
import org.databasebrowser.core.port.RowSource;
import org.junit.jupiter.api.Test;

class CsvServiceTest {
    private static final Path FILE = Path.of("result.csv");
    private static final CsvOptions FULL = new CsvOptions(RowScope.FULL_SOURCE, false, ';',
        StandardCharsets.UTF_8, "", true, 80_000);

    @Test
    void streamsBoundedPagesAndClosesBeforePublishing() {
        var requests = new ArrayList<Integer>();
        var closes = new AtomicInteger();
        var rows = source(requests, closes);

        var csv = new CsvService((target, source, options, cancelled) -> {
            assertEquals(FILE, target);
            assertEquals(FULL, options);
            assertFalse(source.fetch(options.batchSize(), cancelled).complete());
            assertEquals(0, closes.get());
            assertTrue(source.fetch(options.batchSize(), cancelled).complete());
            assertEquals(1, closes.get());
            return 2;
        });

        assertEquals(2, csv.export(FILE, rows, FULL, () -> false));
        assertEquals(List.of(10_000, 10_000), requests);
        assertEquals(1, closes.get());
    }

    @Test
    void rejectsWrongScopeAndReleasesTheSource() {
        var requests = new ArrayList<Integer>();
        var closes = new AtomicInteger();
        var csv = new CsvService((target, source, options, cancelled) -> fail("Wrong scope reached the file port"));

        assertEquals(ErrorCode.INVALID_INPUT, assertThrows(CoreException.class,
            () -> csv.export(FILE, source(requests, closes), CsvOptions.selectedBatch(), () -> false)).code());
        assertTrue(requests.isEmpty());
        assertEquals(1, closes.get());
    }

    @Test
    void releasesSourceWhenCancelledOrFilePortFails() {
        var requests = new ArrayList<Integer>();
        var closes = new AtomicInteger();
        var cancelled = new CsvService((target, source, options, stop) -> source.fetch(1, stop).rows().size());
        assertEquals(ErrorCode.CANCELLED, assertThrows(CoreException.class, () ->
            cancelled.export(FILE, source(requests, closes), FULL, () -> true)).code());
        assertTrue(requests.isEmpty());

        var diskError = new CsvService((target, source, options, stop) -> {
            throw new CoreException(ErrorCode.IO, "write failed");
        });
        assertEquals(ErrorCode.IO, assertThrows(CoreException.class, () ->
            diskError.export(FILE, source(requests, closes), FULL, () -> false)).code());
        assertEquals(2, closes.get());
    }

    private static RowSource source(List<Integer> requests, AtomicInteger closes) {
        return new RowSource() {
            @Override
            public RowScope scope() {
                return RowScope.FULL_SOURCE;
            }

            @Override
            public List<String> columns() {
                return List.of("value");
            }

            @Override
            public SqlBatch fetch(int size, BooleanSupplier cancelled) {
                requests.add(size);
                return new SqlBatch(List.of(new Row(List.of(requests.size()))), requests.size() > 1);
            }

            @Override
            public void close() {
                closes.incrementAndGet();
            }
        };
    }
}
