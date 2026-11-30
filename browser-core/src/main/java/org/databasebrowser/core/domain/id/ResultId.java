package org.databasebrowser.core.domain.id;

import java.util.Objects;
import java.util.UUID;

public record ResultId(UUID value) {
    public ResultId {
        Objects.requireNonNull(value);
    }
}
