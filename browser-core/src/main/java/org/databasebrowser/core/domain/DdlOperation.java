package org.databasebrowser.core.domain;

import java.util.List;

public record DdlOperation(String sql, List<String> warnings, List<String> errors) {
    public DdlOperation {
        warnings = List.copyOf(warnings);
        errors = List.copyOf(errors);
    }
}
