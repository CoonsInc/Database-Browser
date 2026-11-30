package org.databasebrowser.core.domain.sql.result;

import java.util.List;

public record RowBatch(List<Row> rows, boolean complete) {
    public RowBatch {
        rows = List.copyOf(rows);
    }
}
