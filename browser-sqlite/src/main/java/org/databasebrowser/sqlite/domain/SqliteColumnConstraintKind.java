package org.databasebrowser.sqlite.domain;

import java.util.List;

import org.databasebrowser.core.domain.constraints.ColumnConstraintKind;
import org.databasebrowser.core.domain.constraints.ColumnsDetail;

record SqliteColumnConstraintKind(String type, ColumnsDetail detail) implements SqliteConstraintKind, ColumnConstraintKind {
    @Override
    public SqliteColumnConstraintKind withColumns(List<String> columns) {
        return new SqliteColumnConstraintKind(type, new ColumnsDetail(columns));
    }
}
