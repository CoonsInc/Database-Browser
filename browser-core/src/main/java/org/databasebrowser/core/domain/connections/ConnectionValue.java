package org.databasebrowser.core.domain.connections;

public record ConnectionValue(String name, String value) {
    public ConnectionValue {
        if (name == null || name.isBlank() || value == null)
            throw new IllegalArgumentException("connection value");
    }
}
