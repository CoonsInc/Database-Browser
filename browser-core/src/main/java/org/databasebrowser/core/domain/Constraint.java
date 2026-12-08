package org.databasebrowser.core.domain;

import java.util.Objects;
import org.databasebrowser.core.domain.constraints.ConstraintKind;
import org.jspecify.annotations.Nullable;

public record Constraint(@Nullable String name, ConstraintKind kind) {
    public Constraint {
        Objects.requireNonNull(kind);
        Objects.requireNonNull(kind.detail());
    }
}
