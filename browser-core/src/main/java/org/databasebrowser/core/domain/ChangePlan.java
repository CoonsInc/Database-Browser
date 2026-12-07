package org.databasebrowser.core.domain;

import java.util.List;
import java.util.Objects;

public record ChangePlan(String ddl, List<String> warnings, List<String> errors) {
    public ChangePlan {
        Objects.requireNonNull(ddl);
        warnings = List.copyOf(warnings);
        errors = List.copyOf(errors);
    }

    public boolean blocked() {
        return !errors.isEmpty();
    }
}
