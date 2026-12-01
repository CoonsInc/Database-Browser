package org.databasebrowser.core.domain;

import java.util.List;
import java.util.Objects;

public record Schema(String name, List<Table> tables, List<View> views, List<Trigger> unattachedTriggers) {
    public Schema {
        Objects.requireNonNull(name);
        tables = List.copyOf(tables);
        views = List.copyOf(views);
        unattachedTriggers = List.copyOf(unattachedTriggers);
    }
}
