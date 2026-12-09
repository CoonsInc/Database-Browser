package org.databasebrowser.core.domain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;

public record Database(List<Schema> schemas, Map<SchemaObjectRef, List<SchemaObjectRef>> sqlReferences) {
    public Database(List<Schema> schemas) {
        this(schemas, Map.of());
    }

    public Database {
        schemas = List.copyOf(schemas);
        var copiedReferences = new LinkedHashMap<SchemaObjectRef, List<SchemaObjectRef>>();
        sqlReferences.forEach((source, targets) -> copiedReferences.put(source, List.copyOf(targets)));
        sqlReferences = Map.copyOf(copiedReferences);
    }
}
