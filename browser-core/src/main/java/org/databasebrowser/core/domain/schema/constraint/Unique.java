package org.databasebrowser.core.domain.schema.constraint;

import java.util.List;
import java.util.Optional;

public record Unique(Optional<String> name, List<String> columns) implements Constraint {
    public Unique {
        columns = List.copyOf(columns);
    }
}
