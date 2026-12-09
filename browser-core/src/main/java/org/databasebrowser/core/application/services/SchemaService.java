package org.databasebrowser.core.application.services;

import java.nio.file.Path;
import java.util.Objects;
import org.databasebrowser.core.application.DatabaseServices;
import org.databasebrowser.core.application.schema.ChangeValidator;
import org.databasebrowser.core.application.schema.Dependencies;
import org.databasebrowser.core.application.schema.SchemaCatalog;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Index;
import org.databasebrowser.core.domain.SchemaChangeDraft;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;
import org.databasebrowser.core.port.AdapterProvider;
import org.databasebrowser.core.port.TextFilePort;
import org.jspecify.annotations.Nullable;

public final class SchemaService {
    private final DatabaseServices connection;
    private final AdapterProvider adapter;
    private final TextFilePort textFiles;
    private @Nullable Database snapshot;
    private @Nullable Object structureVersion;

    public SchemaService(DatabaseServices connection, AdapterProvider adapter, TextFilePort textFiles) {
        this.connection = connection;
        this.adapter = adapter;
        this.textFiles = textFiles;
    }

    public Database readSchema() {
        synchronized (connection) {
            connection.checkOpen();
            return readCurrentSchema(false);
        }
    }

    public Database refreshSchema() {
        synchronized (connection) {
            connection.checkOpen();
            return readCurrentSchema(true);
        }
    }

    private Database readCurrentSchema(boolean refresh) {
        var reader = adapter.schema();
        Object version = reader.getSchemaVersion();
        if (!refresh && snapshot != null && Objects.equals(version, structureVersion)) {
            return snapshot;
        }
        var database = reader.read();
        if (!Objects.equals(version, reader.getSchemaVersion())) {
            throw new ConflictException("Структура базы изменилась во время чтения схемы");
        }
        snapshot = database;
        structureVersion = version;
        return database;
    }

    public Dependencies findDependencies(SchemaObjectRef object) {
        if (object == null) {
            throw new InvalidInputException("Укажите объект схемы");
        }
        synchronized (connection) {
            connection.checkOpen();
            return new SchemaCatalog(adapter.schema(), readCurrentSchema(false)).dependencies(object);
        }
    }

    public String exportDdl() {
        synchronized (connection) {
            connection.checkOpen();
            return adapter.ddlExporter().export(readCurrentSchema(false));
        }
    }

    public void saveDdl(Path target, String ddl) {
        textFiles.writeText(target, ddl);
    }

    private ChangeValidator createValidator() {
        return new ChangeValidator(adapter.schema()::sameIdentifier);
    }

    private Database readSnapshotForChange() {
        connection.checkOpen();
        if (adapter.readOnly()) {
            throw new UnsupportedFeatureException("Подключение открыто только для чтения");
        }
        return readCurrentSchema(false);
    }

    private SchemaChangeDraft verifyDraft(SchemaChangeDraft draft) {
        var reader = adapter.schema();
        if (!Objects.equals(structureVersion, reader.getSchemaVersion()) || !Objects.equals(draft.revision(), reader.getDatabaseVersion())) {
            throw new ConflictException("База изменилась во время подготовки DDL");
        }
        return draft;
    }

    public SchemaChangeDraft prepareCreateTable(Table table) {
        synchronized (connection) {
            connection.checkOpen();
            return prepareCreateTable(adapter.schema().defaultSchema(), table);
        }
    }

    public SchemaChangeDraft prepareCreateTable(String schema, Table table) {
        synchronized (connection) {
            var current = readSnapshotForChange();
            createValidator().validateCreateTable(current, schema, table);
            return verifyDraft(adapter.schemaChange().prepareCreateTable(schema, table));
        }
    }

    public SchemaChangeDraft prepareDropTable(String schema, String table) {
        synchronized (connection) {
            var current = readSnapshotForChange();
            createValidator().validateDropTable(current, schema, table);
            return verifyDraft(adapter.schemaChange().prepareDropTable(schema, table));
        }
    }

    public SchemaChangeDraft prepareAddColumn(String schema, String table, Column column) {
        synchronized (connection) {
            var current = readSnapshotForChange();
            createValidator().validateAddColumn(current, schema, table, column);
            return verifyDraft(adapter.schemaChange().prepareAddColumn(schema, table, column));
        }
    }

    public SchemaChangeDraft prepareAlterColumn(String schema, String table, String columnName, Column updated) {
        synchronized (connection) {
            var current = readSnapshotForChange();
            createValidator().validateAlterColumn(current, schema, table, columnName, updated);
            return verifyDraft(adapter.schemaChange().prepareAlterColumn(schema, table, columnName, updated));
        }
    }

    public SchemaChangeDraft prepareRenameColumn(String schema, String table, String oldName, String newName) {
        synchronized (connection) {
            var current = readSnapshotForChange();
            createValidator().validateRenameColumn(current, schema, table, oldName, newName);
            return verifyDraft(adapter.schemaChange().prepareRenameColumn(schema, table, oldName, newName));
        }
    }

    public SchemaChangeDraft prepareDropColumn(String schema, String table, String name) {
        synchronized (connection) {
            var current = readSnapshotForChange();
            createValidator().validateDropColumn(current, schema, table, name);
            return verifyDraft(adapter.schemaChange().prepareDropColumn(schema, table, name));
        }
    }

    public SchemaChangeDraft prepareAddConstraint(String schema, String table, Constraint constraint) {
        synchronized (connection) {
            var current = readSnapshotForChange();
            createValidator().validateAddConstraint(current, schema, table, constraint);
            return verifyDraft(adapter.schemaChange().prepareAddConstraint(schema, table, constraint));
        }
    }

    /** Таблица должна быть взята из текущего снимка, полученного через readSchema или refreshSchema. */
    public SchemaChangeDraft prepareDropConstraint(String schema, Table table, int constraintIndex) {
        synchronized (connection) {
            var current = readSnapshotForChange();
            createValidator().validateDropConstraint(current, schema, table, constraintIndex);
            return verifyDraft(adapter.schemaChange().prepareDropConstraint(schema, table, constraintIndex));
        }
    }

    public SchemaChangeDraft prepareCreateIndex(String schema, String table, Index index) {
        synchronized (connection) {
            var current = readSnapshotForChange();
            createValidator().validateCreateIndex(current, schema, table, index);
            return verifyDraft(adapter.schemaChange().prepareCreateIndex(schema, table, index));
        }
    }

    public SchemaChangeDraft prepareDropIndex(String schema, String index) {
        synchronized (connection) {
            var current = readSnapshotForChange();
            createValidator().validateDropIndex(current, schema, index);
            return verifyDraft(adapter.schemaChange().prepareDropIndex(schema, index));
        }
    }

    public SchemaChangeDraft prepareCreateView(String schema, View view) {
        synchronized (connection) {
            var current = readSnapshotForChange();
            createValidator().validateCreateView(current, schema, view);
            return verifyDraft(adapter.schemaChange().prepareCreateView(schema, view));
        }
    }

    public SchemaChangeDraft prepareReplaceView(String schema, View view) {
        synchronized (connection) {
            var current = readSnapshotForChange();
            createValidator().validateReplaceView(current, schema, view);
            return verifyDraft(adapter.schemaChange().prepareReplaceView(schema, view));
        }
    }

    public SchemaChangeDraft prepareDropView(String schema, String view) {
        synchronized (connection) {
            var current = readSnapshotForChange();
            createValidator().validateDropView(current, schema, view);
            return verifyDraft(adapter.schemaChange().prepareDropView(schema, view));
        }
    }

    public void applyChange(SchemaChangeDraft draft) {
        synchronized (connection) {
            connection.checkOpen();
            adapter.schemaChange().apply(draft);
        }
    }
}
