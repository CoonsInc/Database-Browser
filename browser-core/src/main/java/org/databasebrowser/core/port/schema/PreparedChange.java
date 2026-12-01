package org.databasebrowser.core.port.schema;

import java.util.Objects;
import org.databasebrowser.core.domain.ChangePlan;
import org.jspecify.annotations.Nullable;

public record PreparedChange(ChangePlan preview, @Nullable Runnable apply) {
    public PreparedChange {
        Objects.requireNonNull(preview);
        if (preview.blocked() == (apply != null)) {
            throw new IllegalArgumentException("Only a usable plan has an apply action");
        }
    }
}
