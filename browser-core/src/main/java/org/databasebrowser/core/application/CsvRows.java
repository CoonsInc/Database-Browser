package org.databasebrowser.core.application;

import static org.databasebrowser.core.application.AdapterCalls.call;
import static org.databasebrowser.core.application.AdapterCalls.run;

import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.domain.sql.SqlCursor;

final class CsvRows implements SqlCursor {
    private static final int MAX_BATCH = 10_000;

    private final SqlCursor source;
    private List<String> columns;
    private boolean closed;

    CsvRows(SqlCursor source) {
        this.source = Objects.requireNonNull(source);
    }

    @Override
    public List<String> columns() {
        if (columns == null) {
            columns = call(() -> List.copyOf(source.columns()));
        }
        return columns;
    }

    @Override
    public SqlBatch fetch(int size, BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean()) {
            throw new OperationCancelledException("Экспорт отменён");
        }
        if (size < 1) {
            throw new InvalidInputException("Размер порции должен быть положительным");
        }
        if (closed) {
            return new SqlBatch(List.of(), true);
        }

        int requested = Math.min(size, MAX_BATCH);
        var batch = call(() -> source.fetch(requested, cancelled));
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
            run(source::close);
        }
    }
}
