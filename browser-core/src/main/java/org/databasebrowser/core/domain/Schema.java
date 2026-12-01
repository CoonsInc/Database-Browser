package org.databasebrowser.core.domain;

import java.util.List;

public record Schema(String name, List<Table> tables, List<View> views) {
    public Schema {
        if (name == null || name.isBlank())
            throw new IllegalArgumentException("schema name");
        tables = List.copyOf(tables);
        views = List.copyOf(views);
    }
}
