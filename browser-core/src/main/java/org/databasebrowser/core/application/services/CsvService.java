package org.databasebrowser.core.application.services;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.databasebrowser.core.domain.error.AdapterFailureException;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.export.CsvOptions;
import org.databasebrowser.core.domain.sql.Row;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.databasebrowser.core.port.CsvExportPort;

public final class CsvService {
    private final CsvExportPort files;

    public CsvService(CsvExportPort files) {
        this.files = Objects.requireNonNull(files);
    }

    public long exportSelectedBatch(Path target, List<String> columns, SqlBatch batch) {
        return export(target, selectedBatch(columns, batch), CsvOptions.defaults());
    }

    public long export(Path target, SqlCursor source, CsvOptions options) {
        return export(target, source, options, () -> false);
    }

    public long export(Path target, SqlCursor source, CsvOptions options, BooleanSupplier cancelled) {
        try (var rows = new CsvRows(source, cancelled)) {
            if (target == null || options == null || options.charset() == null || options.nullText() == null
                || options.batchSize() < 1 || options.delimiter() == '"' || options.delimiter() == '\r'
                || options.delimiter() == '\n' || options.delimiter() == '\0') {
                throw new InvalidInputException("Недопустимые параметры CSV");
            }

            return files.export(target, rows, options, cancelled);
        } catch (CoreException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new AdapterFailureException("Внутренняя ошибка экспорта CSV").withCause(error);
        }
    }

    public static SqlCursor selectedBatch(List<String> columns, SqlBatch batch) {
        var headers = List.copyOf(columns);
        var rows = batch.rows();
        return new SqlCursor() {
            private int offset;

            @Override
            public List<String> columns() {
                return headers;
            }

            @Override
            public SqlBatch fetch(int size) {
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

    private static final class CsvRows implements SqlCursor {
        private static final int MAX_BATCH = 10_000;

        private final SqlCursor source;
        private final BooleanSupplier cancelled;
        private List<String> columns;
        private boolean closed;

        CsvRows(SqlCursor source, BooleanSupplier cancelled) {
            this.cancelled = Objects.requireNonNull(cancelled);
            this.source = Objects.requireNonNull(source);
        }

        @Override
        public List<String> columns() {
            if (columns == null) {
                columns = List.copyOf(source.columns());
            }
            return columns;
        }

        private void checkCancellation() {
            if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) {
                throw new OperationCancelledException("Экспорт отменён");
            }
        }

        @Override
        public SqlBatch fetch(int size) {
            checkCancellation();
            if (size < 1) {
                throw new InvalidInputException("Размер порции должен быть положительным");
            }
            if (closed) {
                return new SqlBatch(List.of(), true);
            }

            int requested = Math.min(size, MAX_BATCH);
            var batch = source.fetch(requested);
            checkCancellation();
            if (batch == null || batch.rows().size() > requested || batch.rows().isEmpty() && !batch.complete()
                || batch.rows().stream().anyMatch(row -> row.values().size() != columns().size())) {
                throw new InvalidInputException("Некорректная порция CSV");
            }
            if (batch.complete()) {
                // Освобождаем источник до публикации файла.
                close();
            }
            return batch;
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                source.close();
            }
        }
    }
}
