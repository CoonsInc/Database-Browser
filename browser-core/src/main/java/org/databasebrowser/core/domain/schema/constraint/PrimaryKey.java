package org.databasebrowser.core.domain.schema.constraint;

import java.util.List;
import java.util.Optional;

public record PrimaryKey(Optional<String> name, List<String> columns) implements Constraint {
    public PrimaryKey {
        columns = List.copyOf(columns);
    }
}
