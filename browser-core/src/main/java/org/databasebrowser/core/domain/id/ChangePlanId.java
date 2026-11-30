package org.databasebrowser.core.domain.id;

import java.util.Objects;
import java.util.UUID;

public record ChangePlanId(UUID value) {
    public ChangePlanId {
        Objects.requireNonNull(value);
    }
}
