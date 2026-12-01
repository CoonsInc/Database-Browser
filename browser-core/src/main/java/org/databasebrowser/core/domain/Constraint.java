package org.databasebrowser.core.domain;

import java.util.Objects;
import org.databasebrowser.core.domain.constraints.ConstraintDetail;
import org.databasebrowser.core.domain.constraints.ConstraintKind;
import org.jspecify.annotations.Nullable;

public record Constraint(@Nullable String name, ConstraintKind kind, ConstraintDetail detail) {
    public Constraint {
        Objects.requireNonNull(kind);
        Objects.requireNonNull(detail);
    }
}
