package org.databasebrowser.core.application;

import static org.databasebrowser.core.application.AdapterCalls.call;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.databasebrowser.core.domain.sql.Row;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.port.CsvExportPort;
import org.databasebrowser.core.port.CsvOptions;
import org.databasebrowser.core.port.RowScope;
import org.databasebrowser.core.port.RowSource;

public final class CsvService {
    private final CsvExportPort files;

    public CsvService(CsvExportPort files) {
        this.files = Objects.requireNonNull(files);
    }

    public long exportSelectedBatch(Path target, List<String> columns, SqlBatch batch, BooleanSupplier cancelled) {
        return export(target, selectedBatch(columns, batch), CsvOptions.selectedBatch(), cancelled);
    }

    public long export(Path target, RowSource source, CsvOptions options, BooleanSupplier cancelled) {
        try (var rows = new CsvRows(source)) {
            if (target == null || options == null || options.scope() == null || options.scope() != rows.scope()
                || options.charset() == null || options.nullText() == null || options.batchSize() < 1
                || options.delimiter() == '"' || options.delimiter() == '\r' || options.delimiter() == '\n'
                || options.delimiter() == '\0') {
                throw new CoreException(ErrorCode.INVALID_INPUT, "Недопустимая область или параметры CSV");
            }

            return call(() -> files.export(target, rows, options, cancelled));
        }
    }

    public static RowSource selectedBatch(List<String> columns, SqlBatch batch) {
        var headers = List.copyOf(columns);
        var rows = batch.rows();
        return new RowSource() {
            private int offset;

            @Override
            public RowScope scope() {
                return RowScope.SELECTED_BATCH;
            }

            @Override
            public List<String> columns() {
                return headers;
            }

            @Override
            public SqlBatch fetch(int size, BooleanSupplier cancelled) {
                int end = offset + Math.min(size, rows.size() - offset);
                List<Row> page = rows.subList(offset, end);
                offset = end;
                return new SqlBatch(page, end == rows.size());
            }

            @Override
            public void close() {
                offset = rows.size();
            }
        };
    }
}
