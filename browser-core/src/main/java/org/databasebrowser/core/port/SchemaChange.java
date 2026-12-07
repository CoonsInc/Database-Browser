package org.databasebrowser.core.port;

import org.databasebrowser.core.domain.ChangePlan;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Index;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;

public interface SchemaChange {
    default ChangePlan prepareCreateTable(SchemaObjectRef target, Table table) {
        throw unsupported();
    }

    default ChangePlan prepareDropTable(SchemaObjectRef target) {
        throw unsupported();
    }

    default ChangePlan prepareAddColumn(SchemaObjectRef target, Column column) {
        throw unsupported();
    }

    default ChangePlan prepareAlterColumn(SchemaObjectRef target, String existingName, Column column) {
        throw unsupported();
    }

    default ChangePlan prepareDropColumn(SchemaObjectRef target, String name) {
        throw unsupported();
    }

    default ChangePlan prepareCreateIndex(SchemaObjectRef target, String tableName, Index index) {
        throw unsupported();
    }

    default ChangePlan prepareDropIndex(SchemaObjectRef target) {
        throw unsupported();
    }

    default ChangePlan prepareCreateView(SchemaObjectRef target, View view) {
        throw unsupported();
    }

    default ChangePlan prepareReplaceView(SchemaObjectRef target, View view) {
        throw unsupported();
    }

    default ChangePlan prepareDropView(SchemaObjectRef target) {
        throw unsupported();
    }

    private static CoreException unsupported() {
        return new UnsupportedFeatureException("Адаптер не поддерживает это изменение");
    }

    /** Применяет план после проверки ревизии {@link SchemaReader#revision()} под защитой движка. */
    void apply(ChangePlan plan, Object expectedRevision);
}
