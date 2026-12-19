package org.databasebrowser.sqlite.domain.constraints;

import org.databasebrowser.core.domain.constraints.ExpressionConstraintKind;
import org.databasebrowser.core.domain.constraints.ExpressionDetail;

record SqliteExpressionConstraintKind(ExpressionDetail detail)
    implements SqliteConstraintKind, ExpressionConstraintKind {

    @Override
    public String type() {
        return "CHECK";
    }

    @Override
    public SqliteExpressionConstraintKind withExpression(String expression) {
        return new SqliteExpressionConstraintKind(new ExpressionDetail(expression));
    }
}
