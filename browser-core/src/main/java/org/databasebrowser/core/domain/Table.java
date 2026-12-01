package org.databasebrowser.core.domain;

import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

public record Table(String name, List<Column> columns, List<Constraint> constraints,
    List<Trigger> triggers, List<Index> indexes, @Nullable String sourceSql) {
    public Table {
        Objects.requireNonNull(name);
        columns = List.copyOf(columns);
        constraints = List.copyOf(constraints);
        triggers = List.copyOf(triggers);
        indexes = List.copyOf(indexes);
    }
}
