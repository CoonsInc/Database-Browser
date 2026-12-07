package org.databasebrowser.core.domain.schema.change;

import static org.databasebrowser.core.domain.schema.change.ChangeKind.*;

import java.util.EnumSet;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;
import org.jspecify.annotations.Nullable;

public record TableEdit(ChangeKind kind, SchemaObjectRef target, @Nullable Table table) implements SchemaEdit {
    public TableEdit {
        if (!EnumSet.of(CREATE_TABLE, DROP_TABLE).contains(kind)) {
            throw new IllegalArgumentException("Invalid change kind for TableEdit");
        }
    }
}
