package org.databasebrowser.core.domain.export;

import java.util.List;
import org.databasebrowser.core.domain.error.Problem;

public record Ddl(String sql, List<Problem> warnings, boolean independentlyRestorable) {
    public Ddl {
        warnings = List.copyOf(warnings);
    }
}
