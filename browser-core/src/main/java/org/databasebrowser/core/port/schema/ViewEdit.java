package org.databasebrowser.core.port.schema;

import static org.databasebrowser.core.port.schema.ChangeKind.*;

import java.util.EnumSet;
import org.databasebrowser.core.domain.View;
import org.jspecify.annotations.Nullable;

public record ViewEdit(ChangeKind kind, SchemaObjectRef target, @Nullable View view) implements SchemaEdit {
    public ViewEdit {
        if (!EnumSet.of(CREATE_VIEW, ALTER_VIEW, DROP_VIEW).contains(kind)) {
            throw new IllegalArgumentException("Invalid change kind for ViewEdit");
        }
    }
}
