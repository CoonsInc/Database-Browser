package org.databasebrowser.core.domain.sql.value;

import java.time.LocalTime;
import java.util.Objects;

public record TimeValue(LocalTime value) implements SqlValue {
    public TimeValue {
        Objects.requireNonNull(value);
    }
}
