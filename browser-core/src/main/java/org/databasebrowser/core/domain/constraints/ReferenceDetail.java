package org.databasebrowser.core.domain.constraints;

import java.util.List;

public interface ReferenceDetail extends ConstraintDetail {
    String reference();

    default List<String> columns() {
        return List.of();
    }

    default List<String> referencedColumns() {
        return List.of();
    }
}
