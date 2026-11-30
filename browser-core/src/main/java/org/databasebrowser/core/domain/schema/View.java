package org.databasebrowser.core.domain.schema;

import java.util.List;
import org.databasebrowser.core.domain.id.ObjectId;

public record View(ObjectId id, QualifiedName name, String query, List<String> columnNames,
    Definition definition) implements SchemaObject {
    public View {
        columnNames = List.copyOf(columnNames);
    }
}
