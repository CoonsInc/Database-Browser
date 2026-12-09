package org.databasebrowser.core.domain.connections;

public record ConnectionParam(String name, ConnectionParamType type, boolean secret) {
    public ConnectionParam {
        if (name == null || name.isBlank() || type == null) {
            throw new IllegalArgumentException("connection param");
        }
    }
}
