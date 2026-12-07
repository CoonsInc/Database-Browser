package org.databasebrowser.core.application.schema;

import java.util.List;

/** The restoration flag reflects the checks performed by the export scenario. */
public record DdlPreview(String sql, List<String> warnings, boolean independentlyRestorable) {
    public DdlPreview {
        warnings = List.copyOf(warnings);
    }
}
