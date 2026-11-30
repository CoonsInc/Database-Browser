package org.databasebrowser.core.domain.sql.value;

import java.time.LocalDateTime;
import java.util.Objects;

public record TimestampValue(LocalDateTime value) implements SqlValue {
    public TimestampValue {
        Objects.requireNonNull(value);
    }
}
