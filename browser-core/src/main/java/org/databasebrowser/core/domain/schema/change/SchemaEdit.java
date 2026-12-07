package org.databasebrowser.core.domain.schema.change;

import org.databasebrowser.core.domain.schema.SchemaObjectRef;

public sealed interface SchemaEdit permits TableEdit, ColumnEdit, ConstraintEdit, IndexEdit, ViewEdit {
    ChangeKind kind();

    SchemaObjectRef target();
}
