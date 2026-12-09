package org.databasebrowser.core.domain.connections;

import java.util.Objects;

public record ConnectionValue(String name, String value) {
    public ConnectionValue {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Connection parameter name is required");
        }
        Objects.requireNonNull(value);
    }

    @Override
    public String toString() {
        return "ConnectionValue[name=" + name + ", value=<redacted>]";
    }
}
