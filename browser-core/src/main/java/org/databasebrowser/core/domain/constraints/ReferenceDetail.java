package org.databasebrowser.core.domain.constraints;

import java.util.List;

public record ReferenceDetail(String reference, List<String> columns, List<String> referencedColumns)
    implements ConstraintDetail {
    public ReferenceDetail {
        columns = List.copyOf(columns);
        referencedColumns = List.copyOf(referencedColumns);
    }
}
