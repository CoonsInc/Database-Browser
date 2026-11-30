package org.databasebrowser.core.domain.sql.value;

import java.time.LocalDate;
import java.util.Objects;

public record DateValue(LocalDate value) implements SqlValue {
    public DateValue {
        Objects.requireNonNull(value);
    }
}
