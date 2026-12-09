package org.databasebrowser.core.domain.constraints;

import java.util.List;

public non-sealed interface ColumnConstraintKind extends ConstraintKind {
    @Override
    ColumnsDetail detail();

    ColumnConstraintKind withColumns(List<String> columns);
}
