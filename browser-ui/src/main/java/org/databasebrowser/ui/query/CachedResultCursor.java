package org.databasebrowser.ui.query;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import org.databasebrowser.core.domain.sql.Row;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.jspecify.annotations.Nullable;

/**
 * Курсор для экспорта уже полученного результата: сначала отдаёт сохранённые порции,
 * затем дочитывает остаток живого курсора. Исходный запрос не повторяет.
 */
final class CachedResultCursor implements SqlCursor {
    /** Источник остатка результата — обычно {@code size -> cursors.fetch(live, size)}. */
    interface Tail {
        SqlBatch fetch(int size);
    }

    private final List<String> columns;
    private final Deque<SqlBatch> pending;
    private final Runnable tailCloser;
    private @Nullable Tail tail;
    private boolean closed;

    CachedResultCursor(List<String> columns, List<SqlBatch> cached, @Nullable Tail tail, Runnable tailCloser) {
        this.columns = List.copyOf(columns);
        this.pending = new ArrayDeque<>(cached);
        this.tail = tail;
        this.tailCloser = Objects.requireNonNull(tailCloser);
    }

    @Override
    public List<String> columns() {
        return columns;
    }

    @Override
    public SqlBatch fetch(int size) {
        if (closed) {
            return new SqlBatch(List.of(), true);
        }
        SqlBatch batch;
        do {
            if (!pending.isEmpty()) {
                SqlBatch head = pending.peekFirst();
                List<Row> rows = head.rows();
                if (rows.size() > size) {
                    // Ядро не принимает порцию больше запрошенной — режем сохранённую по размеру запроса.
                    pending.pollFirst();
                    pending.addFirst(new SqlBatch(rows.subList(size, rows.size()), head.complete()));
                    batch = new SqlBatch(rows.subList(0, size), false);
                } else {
                    batch = pending.pollFirst();
                }
            } else if (tail != null) {
                batch = tail.fetch(size);
                if (batch.complete()) {
                    tail = null;
                }
            } else {
                return new SqlBatch(List.of(), true);
            }
        } while (batch.rows().isEmpty() && !batch.complete());
        return batch;
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            if (tail != null) {
                tailCloser.run();
            }
        }
    }
}
