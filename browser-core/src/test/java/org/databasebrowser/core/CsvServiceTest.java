package org.databasebrowser.core;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.databasebrowser.core.application.services.CsvService;
import org.databasebrowser.core.domain.error.FileAccessException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.export.CsvOptions;
import org.databasebrowser.core.domain.sql.Row;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.junit.jupiter.api.Test;

class CsvServiceTest {
    private static final Path FILE = Path.of("result.csv");
    private static final CsvOptions FULL = new CsvOptions(false, ';',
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
    void rejectsInvalidFormatAndReleasesTheCursor() {
        var requests = new ArrayList<Integer>();
        var closes = new AtomicInteger();
        var csv = new CsvService((target, source, options, cancelled) -> fail("Invalid format reached the file port"));
        var invalid = new CsvOptions(true, '"', StandardCharsets.UTF_8, "NULL", false, 1);

        assertThrows(InvalidInputException.class,
            () -> csv.export(FILE, source(requests, closes), invalid, () -> false));
        assertTrue(requests.isEmpty());
        assertEquals(1, closes.get());
    }

    @Test
    void releasesSourceWhenCancelledOrFilePortFails() {
        var requests = new ArrayList<Integer>();
        var closes = new AtomicInteger();
        var cancelled = new CsvService((target, source, options, stop) -> source.fetch(1, stop).rows().size());
        assertThrows(OperationCancelledException.class,
            () ->
            cancelled.export(FILE, source(requests, closes), FULL, () -> true));
        assertTrue(requests.isEmpty());

        var diskError = new CsvService((target, source, options, stop) -> {
            throw new FileAccessException("write failed");
        });
        assertThrows(FileAccessException.class,
            () ->
            diskError.export(FILE, source(requests, closes), FULL, () -> false));
        assertEquals(2, closes.get());
    }

    private static SqlCursor source(List<Integer> requests, AtomicInteger closes) {
        return new SqlCursor() {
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
