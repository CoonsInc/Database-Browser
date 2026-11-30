package org.databasebrowser.core.domain.sql.value;

import java.util.Objects;

public record TextValue(String value) implements SqlValue {
    public TextValue {
        Objects.requireNonNull(value);
    }
}
