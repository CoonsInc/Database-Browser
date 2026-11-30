package org.databasebrowser.core.domain.schema;

import java.util.Map;
import java.util.Optional;

public record Definition(Optional<String> originalSql, Map<String, String> attributes, boolean editable) {
    public Definition {
        attributes = Map.copyOf(attributes);
    }
}
