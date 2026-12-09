package org.databasebrowser.sqlite.domain;

import java.util.List;
import org.databasebrowser.core.domain.constraints.ColumnConstraintKind;
import org.databasebrowser.core.domain.constraints.ColumnsDetail;
import org.databasebrowser.core.domain.constraints.ExpressionConstraintKind;
import org.databasebrowser.core.domain.constraints.ExpressionDetail;
import org.databasebrowser.core.domain.constraints.ReferenceConstraintKind;
import org.databasebrowser.core.domain.constraints.ReferenceDetail;

public sealed interface SqliteConstraintKind
    permits SqliteColumnConstraintKind, SqliteExpressionConstraintKind, SqliteReferenceConstraintKind {
    ColumnConstraintKind PRIMARY_KEY = new SqliteColumnConstraintKind("PRIMARY KEY", new ColumnsDetail(List.of()));
    ColumnConstraintKind UNIQUE = new SqliteColumnConstraintKind("UNIQUE", new ColumnsDetail(List.of()));
    ExpressionConstraintKind CHECK = new SqliteExpressionConstraintKind(new ExpressionDetail(""));
    ReferenceConstraintKind FOREIGN_KEY = new SqliteReferenceConstraintKind(new ReferenceDetail("", List.of(), List.of()));
}
