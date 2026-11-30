package org.databasebrowser.core.domain.connection;

import java.util.List;
import java.util.Optional;

public record SupportedType(String name, List<String> parameterNames, Optional<String> description) {
    public SupportedType {
        parameterNames = List.copyOf(parameterNames);
    }
}
