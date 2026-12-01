package org.databasebrowser.core.application.schema;

import java.util.List;

public record DdlPreview(String sql, List<String> warnings, boolean independentlyRestorable) {
    public DdlPreview {
        warnings = List.copyOf(warnings);
    }
}
