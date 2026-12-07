package org.databasebrowser.core.application.schema;

import java.util.List;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;

public record Dependencies(List<SchemaObjectRef> requires, List<SchemaObjectRef> usedBy, boolean complete) {
    public Dependencies {
        requires = List.copyOf(requires);
        usedBy = List.copyOf(usedBy);
    }
}
