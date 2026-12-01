package org.databasebrowser.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.databasebrowser.core.application.CsvService;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.databasebrowser.core.domain.sql.Row;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.io.csv.CsvFiles;
import org.databasebrowser.io.file.LocalTextFiles;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ExportFilesTest {
    @TempDir
    Path folder;

    @Test
    void writesCurrentPageAsUtf8Csv() throws Exception {
        Path target = folder.resolve("result.csv");
        var csv = new CsvService(new CsvFiles());
        var page = new SqlBatch(List.of(new Row(Arrays.asList("a,\"б\"\r\n", null)),
            new Row(List.of(new BigDecimal("12.50"), new byte[] {0, 1}))), false);

        assertEquals(2, csv.exportSelectedBatch(target, List.of("текст", "значение"), page, () -> false));
        assertEquals("текст,значение\r\n\"a,\"\"б\"\"\r\n\",NULL\r\n12.50,AAE=\r\n", Files.readString(target));
    }

    @Test
    void preservesExistingFileAndCleansTemporaryFileWhenCancelled() throws Exception {
        Path target = Files.writeString(folder.resolve("result.csv"), "previous");
        var csv = new CsvService(new CsvFiles());
        var page = new SqlBatch(List.of(new Row(List.of("one")), new Row(List.of("two"))), true);
        var checks = new AtomicInteger();
        var failure = assertThrows(CoreException.class, () ->
            csv.exportSelectedBatch(target, List.of("column"), page, () -> checks.incrementAndGet() == 3));

        assertEquals(ErrorCode.CANCELLED, failure.code());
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
}
