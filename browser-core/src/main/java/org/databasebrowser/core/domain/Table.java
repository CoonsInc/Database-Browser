package org.databasebrowser.core.domain;

import java.util.List;

public record Table(String name, List<Column> columns, List<Constraint> constraints,
    List<Trigger> triggers, List<Index> indexes) {
    public Table {
        if (name == null || name.isBlank())
            throw new IllegalArgumentException("table name");
        columns = List.copyOf(columns);
        constraints = List.copyOf(constraints);
        triggers = List.copyOf(triggers);
        indexes = List.copyOf(indexes);
    }
}
