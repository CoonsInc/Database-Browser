package org.databasebrowser.core.domain.schema;

import java.util.List;
import org.databasebrowser.core.domain.id.ObjectId;
import org.databasebrowser.core.domain.schema.constraint.Constraint;

public record Table(ObjectId id, QualifiedName name, List<Column> columns,
    List<Constraint> constraints, Definition definition) implements SchemaObject {
    public Table {
        columns = List.copyOf(columns);
        constraints = List.copyOf(constraints);
    }
}
