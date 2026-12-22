package org.databasebrowser.io.csv;

import java.io.IOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.databasebrowser.core.domain.error.FileAccessException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.export.CsvOptions;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.databasebrowser.core.port.CsvExportPort;
import org.databasebrowser.io.file.StagedFile;

public final class CsvFiles implements CsvExportPort {
    @Override
    public long export(Path target, SqlCursor rows, CsvOptions options) {
        return export(target, rows, options, () -> false);
    }

    @Override
    public long export(Path target, SqlCursor rows, CsvOptions options, BooleanSupplier cancelled) {
        checkCancellation(cancelled);
        try (var file = new StagedFile(target)) {
            long count = 0;
            try (var writer = file.writer(options.charset())) {
                if (options.header()) {
                    writeLine(writer, rows.columns(), options);
                }
                boolean complete;
                do {
                    var batch = rows.fetch(options.batchSize());
                    for (var row : batch.rows()) {
                        checkCancellation(cancelled);
                        writeLine(writer, row.values(), options);
                        count++;
                    }
                    complete = batch.complete();
                } while (!complete);
            }
            checkCancellation(cancelled);
            file.publish();
            return count;
        } catch (IOException | SecurityException e) {
            throw new FileAccessException("Не удалось записать CSV").withCause(e);
        }
    }

    private static void writeLine(Writer writer, List<?> fields, CsvOptions options) throws IOException {
        for (int i = 0; i < fields.size(); i++) {
            if (i > 0) {
                writer.write(options.delimiter());
            }
            String field = format(fields.get(i), options.nullText());
            if (field.indexOf(options.delimiter()) >= 0 || field.indexOf('"') >= 0
                || field.indexOf('\r') >= 0 || field.indexOf('\n') >= 0) {
                writer.write('"');
                writer.write(field.replace("\"", "\"\""));
                writer.write('"');
            } else {
                writer.write(field);
            }
        }
        writer.write("\r\n");
    }

    private static String format(Object value, String nullText) {
        if (value == null) {
            return nullText;
        }
        if (value instanceof byte[] bytes) {
            return Base64.getEncoder().encodeToString(bytes);
        }
        if (value instanceof BigDecimal number) {
            return number.toPlainString();
        }
        return value.toString();
    }

    private static void checkCancellation(BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) {
            throw new OperationCancelledException("Экспорт отменён");
        }
    }
}
