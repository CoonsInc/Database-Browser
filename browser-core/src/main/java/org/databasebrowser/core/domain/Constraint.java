package org.databasebrowser.core.domain;

import org.databasebrowser.core.domain.constraints.ConstraintDetail;
import org.databasebrowser.core.domain.constraints.ConstraintKind;
import org.jspecify.annotations.Nullable;

public record Constraint(@Nullable String name, ConstraintKind kind, ConstraintDetail detail) {
    public Constraint {
        if ((name != null && name.isBlank()) || kind == null || detail == null)
            throw new IllegalArgumentException("constraint");
    }
}
