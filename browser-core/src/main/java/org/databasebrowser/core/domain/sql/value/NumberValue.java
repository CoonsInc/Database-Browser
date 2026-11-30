package org.databasebrowser.core.domain.sql.value;

import java.math.BigDecimal;
import java.util.Objects;

public record NumberValue(BigDecimal value) implements SqlValue {
    public NumberValue {
        Objects.requireNonNull(value);
    }
}
