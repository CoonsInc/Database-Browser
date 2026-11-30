package org.databasebrowser.core.domain.schema;

import java.util.Map;
import java.util.Optional;

/** Пустой Optional означает отсутствие DEFAULT, строка «NULL» задаёт DEFAULT NULL. */
public record Column(String name, DataType type, boolean nullable,
    Optional<String> defaultExpression, Map<String, String> attributes) {
    public Column {
        attributes = Map.copyOf(attributes);
    }
}
