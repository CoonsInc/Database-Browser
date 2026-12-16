package org.databasebrowser.core.application.services;

import java.util.LinkedHashMap;
import java.util.List;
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

        SqlBatch batch;
        if (index < loaded) {
            batch = java.util.Objects.requireNonNull(disk).read(index);
        } else {
            if (failure != null) {
                throw failure;
            }
            try {
                batch = source.fetch(pageSize);
            } catch (RuntimeException e) {
                // Курсор мог закрыться. Нельзя экспортировать обрывок как полный результат.
                failure = e;
                throw e;
            }
            loaded++;
            complete = batch.complete();
        }
        long size = estimate(batch);
        memory.put(index, new Page(batch, size));
        bytes += size;
        trim();
        return batch;
    }

    private void trim() {
        while (bytes > budget) {
            var oldest = memory.entrySet().iterator().next();
            if (disk == null) {
                disk = storageFactory.get();
            }
            int index = oldest.getKey();
            if (!disk.contains(index)) {
                disk.write(index, oldest.getValue().batch());
            }
            bytes -= memory.remove(index).bytes();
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
