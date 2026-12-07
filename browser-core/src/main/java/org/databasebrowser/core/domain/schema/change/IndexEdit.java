package org.databasebrowser.core.domain.schema.change;

import static org.databasebrowser.core.domain.schema.change.ChangeKind.*;

import java.util.EnumSet;
import org.databasebrowser.core.domain.Index;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;
import org.jspecify.annotations.Nullable;

public record IndexEdit(ChangeKind kind, SchemaObjectRef target, @Nullable String tableName, @Nullable Index index) implements SchemaEdit {
    public IndexEdit {
        if (!EnumSet.of(CREATE_INDEX, DROP_INDEX).contains(kind)) {
            throw new IllegalArgumentException("Invalid change kind for IndexEdit");
        }
    }
}
