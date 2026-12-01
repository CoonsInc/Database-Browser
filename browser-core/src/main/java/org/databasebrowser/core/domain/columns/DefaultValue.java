package org.databasebrowser.core.domain.columns;

public record DefaultValue(String expression) implements ColumnValue {
    public DefaultValue {
        if (expression == null || expression.isBlank()) {
            throw new IllegalArgumentException("default value");
        }
    }
}
