package org.databasebrowser.core.domain;

import org.databasebrowser.core.domain.columns.ColumnValue;
import org.jspecify.annotations.Nullable;

public record Column(String name, DataType type, boolean nullable, @Nullable ColumnValue value) {
    public Column {
        if (name == null || name.isBlank() || type == null)
            throw new IllegalArgumentException("column");
    }
}
