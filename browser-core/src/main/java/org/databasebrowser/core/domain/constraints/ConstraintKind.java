package org.databasebrowser.core.domain.constraints;

public sealed interface ConstraintKind
    permits ColumnConstraintKind, ExpressionConstraintKind, ReferenceConstraintKind {
    String type();

    ConstraintDetail detail();
}
