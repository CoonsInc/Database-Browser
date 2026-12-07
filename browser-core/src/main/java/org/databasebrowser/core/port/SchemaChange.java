package org.databasebrowser.core.port;

import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Index;
import org.databasebrowser.core.domain.SchemaChangeDraft;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;

public interface SchemaChange {
    default SchemaChangeDraft prepareCreateTable(SchemaObjectRef target, Table table) {
        throw unsupported();
    }

    default SchemaChangeDraft prepareDropTable(SchemaObjectRef target) {
        throw unsupported();
    }

    default SchemaChangeDraft prepareAddColumn(SchemaObjectRef target, Column column) {
        throw unsupported();
    }

    default SchemaChangeDraft prepareAlterColumn(SchemaObjectRef target, String existingName, Column column) {
        throw unsupported();
    }

    default SchemaChangeDraft prepareDropColumn(SchemaObjectRef target, String name) {
        throw unsupported();
    }

    default SchemaChangeDraft prepareCreateIndex(SchemaObjectRef target, String tableName, Index index) {
        throw unsupported();
    }

    default SchemaChangeDraft prepareDropIndex(SchemaObjectRef target) {
        throw unsupported();
    }

    default SchemaChangeDraft prepareCreateView(SchemaObjectRef target, View view) {
        throw unsupported();
    }

    default SchemaChangeDraft prepareReplaceView(SchemaObjectRef target, View view) {
        throw unsupported();
    }

    default SchemaChangeDraft prepareDropView(SchemaObjectRef target) {
        throw unsupported();
    }

    private static CoreException unsupported() {
        return new UnsupportedFeatureException("Адаптер не поддерживает это изменение");
    }

    /** Применяет план после проверки ревизии {@link SchemaReader#revision()} под защитой движка. */
    void apply(SchemaChangeDraft plan, Object expectedRevision);
}
