package org.databasebrowser.core.application.services;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.function.Supplier;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.databasebrowser.core.port.ResultStorage;
import org.jspecify.annotations.Nullable;

/** Источник читается последовательно. Просмотр и экспорт используют общие страницы. */
public final class QueryResult implements AutoCloseable {
    private record Page(SqlBatch batch, long bytes) {}

    private final SqlCursor source;
    private final List<String> columns;
    private final OptionalLong affected;
    private final int pageSize;
    private final long budget;
    private final Supplier<ResultStorage> storageFactory;
    private final LinkedHashMap<Integer, Page> memory = new LinkedHashMap<>(16, 0.75f, true);
    private @Nullable ResultStorage disk;
    private long bytes;
    private int loaded;
    private long loadedRows;
    private boolean complete;
    private boolean closed;
    private @Nullable RuntimeException failure;

    public QueryResult(SqlCursor source, int pageSize, long budget, Supplier<ResultStorage> storageFactory) {
        if (pageSize < 1 || budget < 0) {
            throw new IllegalArgumentException();
        }
        this.source = source;
        this.columns = List.copyOf(source.columns());
        this.affected = source.rowsAffected();
        this.pageSize = pageSize;
        this.budget = budget;
        this.storageFactory = storageFactory;
    }

    public List<String> columns() {
        return columns;
    }

    public OptionalLong rowsAffected() {
        return affected;
    }

    /** Точный итог исходного запроса после чтения последней страницы, в том числе через экспорт. */
    public synchronized OptionalLong totalRows() {
        return complete ? OptionalLong.of(loadedRows) : OptionalLong.empty();
    }

    public synchronized SqlBatch page(int index) {
        if (closed) {
            throw new IllegalStateException("Результат закрыт");
        }
        if (index < 0 || index > loaded || (index == loaded && complete)) {
            throw new IndexOutOfBoundsException(index);
        }
        var cached = memory.get(index);
        if (cached != null) {
            return cached.batch();
        }

        if (index < loaded) {
            var batch = Objects.requireNonNull(disk).read(index);
            if (failure == null) {
                cache(index, batch);
            }
            return batch;
        }
        if (failure != null) {
            throw failure;
        }
        try {
            var batch = source instanceof SqlCursorService cursor
                ? cursor.fetchPage(pageSize) : source.fetch(pageSize);
            cache(index, batch);
            loaded++;
            loadedRows += batch.rows().size();
            complete = batch.complete();
            return batch;
        } catch (RuntimeException e) {
            // Источник уже мог продвинуться. Повторное чтение пропустило бы страницу.
            failure = e;
            throw e;
        }
    }

    private void cache(int index, SqlBatch batch) {
        long size = estimate(batch);
        if (size > budget) {
            spill(index, batch);
            return;
        }
        while (bytes > budget - size) {
            var oldest = memory.entrySet().iterator().next();
            spill(oldest.getKey(), oldest.getValue().batch());
            bytes -= memory.remove(oldest.getKey()).bytes();
        }
        memory.put(index, new Page(batch, size));
        bytes += size;
    }

    private void spill(int index, SqlBatch batch) {
        if (disk == null) {
            disk = storageFactory.get();
        }
        if (!disk.contains(index)) {
            disk.write(index, batch);
        }
    }

    private static long estimate(SqlBatch batch) {
        long size = 128;
        for (var row : batch.rows()) {
            size += 64;
            for (var value : row.values()) {
                size += 48;
                if (value instanceof byte[] data) {
                    size += data.length;
                } else if (value instanceof String text) {
                    size += 2L * text.length();
                }
            }
        }
        return size;
    }

    public SqlCursor exportCursor() {
        return new SqlCursor() {
            private int index;
            private int offset;
            private boolean done;

            @Override
            public List<String> columns() {
                return columns;
            }

            @Override
            public SqlBatch fetch(int size) {
                if (size < 1) {
                    throw new InvalidInputException("Размер порции должен быть положительным");
                }
                if (done) {
                    return new SqlBatch(List.of(), true);
                }
                var batch = page(index);
                var rows = batch.rows();
                int end = offset + Math.min(size, rows.size() - offset);
                var part = rows.subList(offset, end);
                offset = end;
                if (end == rows.size()) {
                    index++;
                    offset = 0;
                    done = batch.complete();
                }
                return new SqlBatch(part, done);
            }

            @Override
            public void close() {
                done = true;
            }
        };
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        memory.clear();
        try {
            source.close();
        } finally {
            if (disk != null) {
                disk.close();
            }
        }
    }
}
