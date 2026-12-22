package org.databasebrowser.core.port;

import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.Index;
import org.databasebrowser.core.domain.SchemaChangeDraft;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;

public interface SchemaChange {
    /** Снимок действителен только на время подготовки одного предпросмотра. */
    default SchemaChange forSnapshot(Database snapshot) {
        return this;
    }

    default SchemaChangeDraft prepareCreateTable(String schema, Table table) {
        throw unsupported();
    }

    default SchemaChangeDraft prepareDropTable(String schema, String table) {
        throw unsupported();
    }

    default SchemaChangeDraft prepareAddColumn(String schema, String table, Column column) {
        throw unsupported();
    }

    /** Готовит изменение определения существующего столбца с сохранением его имени. */
    default SchemaChangeDraft prepareAlterColumn(String schema, String table, String columnName, Column updated) {
        throw unsupported();
    }

    default SchemaChangeDraft prepareRenameColumn(String schema, String table, String oldName, String newName) {
        throw unsupported();
    }

    default SchemaChangeDraft prepareDropColumn(String schema, String table, String name) {
        throw unsupported();
    }

    default SchemaChangeDraft prepareAddConstraint(String schema, String table, Constraint constraint) {
        throw unsupported();
    }

    /** Позиция с нуля в списке ограничений переданной таблицы из снимка схемы. */
    default SchemaChangeDraft prepareDropConstraint(String schema, Table table, int constraintIndex) {
        throw unsupported();
    }

    default SchemaChangeDraft prepareCreateIndex(String schema, String table, Index index) {
        throw unsupported();
    }

    default SchemaChangeDraft prepareDropIndex(String schema, String index) {
        throw unsupported();
    }

    default SchemaChangeDraft prepareCreateView(String schema, View view) {
        throw unsupported();
    }

    default SchemaChangeDraft prepareReplaceView(String schema, View view) {
        throw unsupported();
    }

    default SchemaChangeDraft prepareDropView(String schema, String view) {
        throw unsupported();
    }

    private static CoreException unsupported() {
        return new UnsupportedFeatureException("Адаптер не поддерживает это изменение");
    }

    /** Применяет план после проверки ревизии {@link SchemaReader#getDatabaseVersion()} под защитой движка. */
    void apply(SchemaChangeDraft draft);
}
