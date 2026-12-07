package org.databasebrowser.core.domain;

import java.util.List;
import java.util.Objects;

public record SchemaChangeDraft(String ddl, List<String> warnings, List<String> errors) {
    public SchemaChangeDraft {
        Objects.requireNonNull(ddl);
        warnings = List.copyOf(warnings);
        errors = List.copyOf(errors);
    }

    public boolean blocked() {
        return !errors.isEmpty();
    }
}
