package org.databasebrowser.core.domain.schema.change;

import static org.databasebrowser.core.domain.schema.change.ChangeKind.*;

import java.util.EnumSet;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;
import org.jspecify.annotations.Nullable;

public record ColumnEdit(ChangeKind kind, SchemaObjectRef target, @Nullable String existingName, @Nullable Column column) implements SchemaEdit {
    public ColumnEdit {
        if (!EnumSet.of(ADD_COLUMN, ALTER_COLUMN, DROP_COLUMN).contains(kind)) {
            throw new IllegalArgumentException("Invalid change kind for ColumnEdit");
        }
    }
}
