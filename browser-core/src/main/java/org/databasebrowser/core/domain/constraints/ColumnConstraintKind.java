package org.databasebrowser.core.domain.constraints;

import java.util.List;

public non-sealed interface ColumnConstraintKind extends ConstraintKind {
    @Override
    ColumnsDetail detail();

    boolean isPrimaryKey();

    ColumnConstraintKind withColumns(List<String> columns);
}
