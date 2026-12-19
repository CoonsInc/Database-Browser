package org.databasebrowser.sqlite.domain.constraints;

import java.util.List;

import org.databasebrowser.core.domain.constraints.ColumnConstraintKind;
import org.databasebrowser.core.domain.constraints.ColumnsDetail;

record SqliteColumnConstraintKind(Kind kind, ColumnsDetail detail) implements SqliteConstraintKind, ColumnConstraintKind {

    enum Kind { PRIMARY_KEY, UNIQUE }

    SqliteColumnConstraintKind(Kind kind) {
        this(kind, new ColumnsDetail(List.of()));
    }

    @Override
    public boolean isPrimaryKey() {
        return kind == Kind.PRIMARY_KEY;
    }

    @Override
    public String type() {
        return switch (kind) {
            case PRIMARY_KEY -> "PRIMARY KEY";
            case UNIQUE -> "UNIQUE";
        };
    }

    @Override
    public SqliteColumnConstraintKind withColumns(List<String> columns) {
        return new SqliteColumnConstraintKind(kind, new ColumnsDetail(columns));
    }
}
