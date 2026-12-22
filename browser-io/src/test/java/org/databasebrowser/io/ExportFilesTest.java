package org.databasebrowser.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.databasebrowser.core.application.services.CsvService;
import org.databasebrowser.core.application.services.QueryResult;
import org.databasebrowser.core.domain.error.FileAccessException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.export.CsvOptions;
import org.databasebrowser.core.domain.sql.Row;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.databasebrowser.io.cache.TemporaryResultStorage;
import org.databasebrowser.io.csv.CsvFiles;
import org.databasebrowser.io.file.LocalTextFiles;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ExportFilesTest {
    @TempDir
    Path folder;

    @Test
    void cancellingDuringFetchKeepsThePageAndAllowsFullReExport() throws Exception {
        Path target = Files.writeString(folder.resolve("result.csv"), "previous");
        var csv = new CsvService(new CsvFiles());
        var cancelled = new AtomicBoolean();
        var reads = new AtomicInteger();
        var source = new SqlCursor() {
            @Override
            public List<String> columns() {
                return List.of("id");
            }

            @Override
            public SqlBatch fetch(int size) {
                int id = reads.incrementAndGet();
                if (id == 2) {
                    cancelled.set(true);
                }
                return new SqlBatch(List.of(new Row(List.of(BigDecimal.valueOf(id)))), id == 3);
            }

            @Override
            public void close() {}
        };

        try (var result = new QueryResult(source, 1, 0, TemporaryResultStorage::new)) {
            result.page(0);
            assertThrows(OperationCancelledException.class, () ->
                csv.export(target, result.exportCursor(), CsvOptions.defaults(), cancelled::get));
            assertEquals("previous", Files.readString(target));
            assertEquals(2, reads.get());
            assertEquals(BigDecimal.valueOf(2), result.page(1).rows().get(0).valueAt(0));
            assertEquals(BigDecimal.ONE, result.page(0).rows().get(0).valueAt(0));

            assertEquals(3, csv.export(target, result.exportCursor(), CsvOptions.defaults()));
            assertEquals("id\r\n1\r\n2\r\n3\r\n", Files.readString(target));
            assertEquals(3, reads.get());
        }
    }

    @Test
    void writesCurrentPageAsUtf8Csv() throws Exception {
        Path target = folder.resolve("result.csv");
        var csv = new CsvService(new CsvFiles());
        var page = new SqlBatch(List.of(new Row(Arrays.asList("a,\"б\"\r\n", null)),
            new Row(List.of(new BigDecimal("12.50"), new byte[] {0, 1}))), false);

        assertEquals(2, csv.exportSelectedBatch(target, List.of("текст", "значение"), page));
        assertEquals("текст,значение\r\n\"a,\"\"б\"\"\r\n\",NULL\r\n12.50,AAE=\r\n", Files.readString(target));
    }

    @Test
    void preservesExistingFileAndCleansTemporaryFileWhenCancelled() throws Exception {
        Path target = Files.writeString(folder.resolve("result.csv"), "previous");
        var csv = new CsvService(new CsvFiles());
        var page = new SqlBatch(List.of(new Row(List.of("one")), new Row(List.of("two"))), true);
        var source = new SqlCursor() {
            @Override
            public List<String> columns() {
                return List.of("column");
            }

            @Override
            public SqlBatch fetch(int size) {
                Thread.currentThread().interrupt();
                return page;
            }

            @Override
            public void close() {}
        };
        try {
            assertThrows(OperationCancelledException.class,
                () -> csv.export(target, source, CsvOptions.defaults()));
        } finally {
            Thread.interrupted();
        }

        assertEquals("previous", Files.readString(target));
        try (var entries = Files.list(folder)) {
            assertEquals(List.of(target), entries.toList());
        }
    }

    @Test
    void writesTheExactDdlPreview() throws Exception {
        Path target = Files.writeString(folder.resolve("schema.sql"), "old");
        String preview = "CREATE TABLE \"схема\" (id INTEGER);\n\n";

        new LocalTextFiles().writeText(target, preview);

        assertEquals(preview, Files.readString(target));
    }

    @Test
    void preservesIoCauseWhenDirectoryIsMissing() throws IOException {
        var file = Files.createFile(folder.resolve("file"));
        var csv = new CsvService(new CsvFiles());
        var error = assertThrows(FileAccessException.class, () -> csv.exportSelectedBatch(
            file.resolve("output.csv"), List.of("value"), new SqlBatch(List.of(), true)));
        assertInstanceOf(IOException.class, error.getCause());
    }
}
