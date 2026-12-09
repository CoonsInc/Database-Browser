package org.databasebrowser.core.domain.constraints;

public sealed interface ConstraintDetail permits ColumnsDetail, ExpressionDetail, ReferenceDetail {}
