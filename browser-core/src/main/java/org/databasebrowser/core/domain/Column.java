package org.databasebrowser.core.domain;

import java.util.Objects;
import org.databasebrowser.core.domain.columns.ColumnValue;
import org.jspecify.annotations.Nullable;

public record Column(String name, DataType type, boolean nullable, @Nullable ColumnValue value) {
    public Column {
        Objects.requireNonNull(name);
        Objects.requireNonNull(type);
    }
}
