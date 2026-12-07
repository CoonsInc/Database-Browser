package org.databasebrowser.core.domain.schema.change;

import static org.databasebrowser.core.domain.schema.change.ChangeKind.*;

import java.util.EnumSet;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;
import org.jspecify.annotations.Nullable;

public record ConstraintEdit(ChangeKind kind, SchemaObjectRef target, @Nullable String existingName, @Nullable Constraint constraint) implements SchemaEdit {
    public ConstraintEdit {
        if (!EnumSet.of(ADD_CONSTRAINT, DROP_CONSTRAINT).contains(kind)) {
            throw new IllegalArgumentException("Invalid change kind for ConstraintEdit");
        }
    }
}
