package org.databasebrowser.core.domain.constraints;

public non-sealed interface ExpressionConstraintKind extends ConstraintKind {
    @Override
    ExpressionDetail detail();

    ExpressionConstraintKind withExpression(String expression);
}
