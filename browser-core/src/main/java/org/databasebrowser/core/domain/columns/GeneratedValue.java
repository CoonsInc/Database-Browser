package org.databasebrowser.core.domain.columns;

public record GeneratedValue(String expression, GeneratedMode mode) implements ColumnValue {
    public GeneratedValue {
        if (expression == null || expression.isBlank() || mode == null) {
            throw new IllegalArgumentException("generated value");
        }
    }
}
