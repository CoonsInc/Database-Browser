package org.databasebrowser.core.domain.sql;

import java.util.List;

public record SqlBatch(List<Row> rows, boolean complete) {
    public SqlBatch {
        rows = List.copyOf(rows);
    }
}
