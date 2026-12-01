package org.databasebrowser.core.port.schema;

public sealed interface SchemaEdit permits TableEdit, ColumnEdit, ConstraintEdit, IndexEdit, ViewEdit {
    ChangeKind kind();

    SchemaObjectRef target();
}
