package org.databasebrowser.core.domain.change.plan;

import java.util.Objects;

public record PreparedChange(ChangePlan preview, ExecutionRecipe recipe) {
    public PreparedChange {
        Objects.requireNonNull(preview);
        Objects.requireNonNull(recipe);
    }
}
