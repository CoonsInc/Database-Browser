package org.databasebrowser.core.domain.schema.constraint;

import java.util.List;
import java.util.Optional;
import org.databasebrowser.core.domain.schema.QualifiedName;

public record ForeignKey(Optional<String> name, List<String> columns,
    QualifiedName referencedTable, List<String> referencedColumns, ForeignKeyAction onDelete,
    ForeignKeyAction onUpdate) implements Constraint {
    public ForeignKey {
        columns = List.copyOf(columns);
        referencedColumns = List.copyOf(referencedColumns);
    }
}
