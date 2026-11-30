package org.databasebrowser.core.domain.sql.value;

import java.time.OffsetDateTime;
import java.util.Objects;

public record OffsetTimestampValue(OffsetDateTime value) implements SqlValue {
    public OffsetTimestampValue {
        Objects.requireNonNull(value);
    }
}
