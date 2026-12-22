package org.databasebrowser.ui.query;

import java.util.List;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.domain.sql.SqlCursor;

/** Отдаёт не больше limit строк исходного курсора; после лимита завершает поток терминальной порцией. */
final class LimitedCursor implements SqlCursor {
    private final SqlCursor source;
    private final int limit;
    private int emittedRows;
    private boolean done;
    private boolean closed;
    private volatile boolean limitApplied;

    LimitedCursor(SqlCursor source, int limit) {
        if (source == null || limit < 1) {
            throw new InvalidInputException("Лимит строк должен быть положительным");
        }
        this.source = source;
        this.limit = limit;
    }

    @Override
    public List<String> columns() {
        return source.columns();
    }

    @Override
    public SqlBatch fetch(int size) {
        if (size < 1) {
            throw new InvalidInputException("Размер порции должен быть положительным");
        }
        if (done || closed) {
            return new SqlBatch(List.of(), true);
        }
        int remaining = limit - emittedRows;
        if (remaining <= 0) {
            done = true;
            return new SqlBatch(List.of(), true);
        }
        int requested = Math.min(size, remaining);
        var batch = source.fetch(requested);
        if (batch == null) {
            throw new InvalidInputException("Некорректная порция CSV");
        }
        var rows = batch.rows();
        if (rows.size() > requested || rows.isEmpty() && !batch.complete()) {
            throw new InvalidInputException("Некорректная порция CSV");
        }
        emittedRows += rows.size();
        boolean complete;
        if (batch.complete()) {
            complete = true;
            done = true;
        } else if (emittedRows >= limit) {
            complete = true;
            done = true;
            limitApplied = true;
        } else {
            complete = false;
        }
        return new SqlBatch(rows, complete);
    }

    /** true, если курсор остановлен лимитом, а в исходном источнике ещё оставались строки. */
    boolean limitApplied() {
        return limitApplied;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        done = true;
        source.close();
    }
}
