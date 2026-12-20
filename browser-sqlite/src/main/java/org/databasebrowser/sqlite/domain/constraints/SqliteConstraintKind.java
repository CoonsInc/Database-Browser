package org.databasebrowser.sqlite.domain.constraints;

import java.util.List;

import org.databasebrowser.core.domain.constraints.ColumnConstraintKind;
import org.databasebrowser.core.domain.constraints.ExpressionConstraintKind;
import org.databasebrowser.core.domain.constraints.ExpressionDetail;
import org.databasebrowser.core.domain.constraints.ReferenceConstraintKind;
import org.databasebrowser.core.domain.constraints.ReferenceDetail;
import org.databasebrowser.sqlite.domain.constraints.SqliteColumnConstraintKind.Kind;

public sealed interface SqliteConstraintKind
    permits SqliteColumnConstraintKind, SqliteExpressionConstraintKind, SqliteReferenceConstraintKind {

    ColumnConstraintKind PRIMARY_KEY = new SqliteColumnConstraintKind(Kind.PRIMARY_KEY);
    ColumnConstraintKind UNIQUE = new SqliteColumnConstraintKind(Kind.UNIQUE);
    ExpressionConstraintKind CHECK = new SqliteExpressionConstraintKind(new ExpressionDetail(""));
    ReferenceConstraintKind FOREIGN_KEY =
        new SqliteReferenceConstraintKind(new ReferenceDetail("", List.of(), List.of()));

    default boolean isPrimaryKey() {
        return false;
    }
}
