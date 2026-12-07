package org.databasebrowser.core.application.services;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Function;
import org.databasebrowser.core.application.DatabaseServices;
import org.databasebrowser.core.application.schema.ChangeValidator;
import org.databasebrowser.core.application.schema.Dependencies;
import org.databasebrowser.core.application.schema.SchemaCatalog;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.DataType;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Index;
import org.databasebrowser.core.domain.Schema;
import org.databasebrowser.core.domain.SchemaChangeDraft;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.columns.GeneratedMode;
import org.databasebrowser.core.domain.constraints.ConstraintKind;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.ResourceNotFoundException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.core.domain.schema.ObjectKind;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;
import org.databasebrowser.core.domain.triggers.TriggerEvent;
import org.databasebrowser.core.domain.triggers.TriggerTiming;
import org.databasebrowser.core.port.AdapterProvider;
import org.databasebrowser.core.port.SchemaChange;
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

    public boolean canCreateTable() {
        synchronized (connection) {
            connection.checkOpen();
            return !adapter.readOnly();
        }
    }

    public List<DataType> availableTypes() {
        synchronized (connection) {
            connection.checkOpen();
            return List.copyOf(adapter.vocabulary().availableDataType());
        }
    }

    public List<ConstraintKind> availableConstraintKinds() {
        synchronized (connection) {
            connection.checkOpen();
            return List.copyOf(adapter.vocabulary().availableConstraintKind());
        }
    }

    public Optional<ConstraintKind> primaryKeyKind() {
        synchronized (connection) {
            connection.checkOpen();
            return adapter.vocabulary().availableConstraintKind().stream()
                .filter(ConstraintKind::primaryKey).findFirst();
        }
    }

    public List<GeneratedMode> availableGeneratedModes() {
        synchronized (connection) {
            connection.checkOpen();
            return List.copyOf(adapter.vocabulary().availableGeneratedMode());
        }
    }

    public List<TriggerEvent> availableTriggerEvents() {
        synchronized (connection) {
            connection.checkOpen();
            return List.copyOf(adapter.vocabulary().availableTriggerEvent());
        }
    }

    public List<TriggerTiming> availableTriggerTimings() {
        synchronized (connection) {
            connection.checkOpen();
            return List.copyOf(adapter.vocabulary().availableTriggerTiming());
        }
    }

    public Database readSchema() {
        synchronized (connection) {
            connection.checkOpen();
            return currentSchema(false);
        }
    }

    public Database refreshSchema() {
        synchronized (connection) {
            connection.checkOpen();
            return currentSchema(true);
        }
    }

    private Database currentSchema(boolean refresh) {
        var reader = adapter.schema();
        Object version = reader.schemaRevision();
        if (!refresh && snapshot != null && Objects.equals(version, structureVersion)) {
            return snapshot;
        }
        var database = reader.read();
        if (!Objects.equals(version, reader.schemaRevision())) {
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
            return new SchemaCatalog(adapter.schema(), currentSchema(false)).dependencies(object);
        }
    }

    public SchemaChangeDraft prepareCreateTable(Table table) {
        synchronized (connection) {
            connection.checkOpen();
            return prepareCreateTable(adapter.schema().defaultSchema(), table);
        }
    }

    public SchemaChangeDraft prepareCreateTable(String schema, Table table) {
        return prepare(ObjectKind.TABLE, schema, table == null ? "" : table.name(), true, null,
            (validator, existing) -> validator.createTable(table),
            changes -> changes.prepareCreateTable(schema, table));
    }

    public SchemaChangeDraft prepareDropTable(String schema, String table) {
        return prepare(ObjectKind.TABLE, schema, table, false, null,
            (validator, existing) -> {},
            changes -> changes.prepareDropTable(schema, table));
    }

    public SchemaChangeDraft prepareAddColumn(String schema, String table, Column column) {
        return prepare(ObjectKind.TABLE, schema, table, false, null,
            (validator, existing) -> validator.addColumn(column, existing),
            changes -> changes.prepareAddColumn(schema, table, column));
    }

    public SchemaChangeDraft prepareRenameColumn(String schema, String table, String oldName, String newName) {
        return prepare(ObjectKind.TABLE, schema, table, false, null,
            (validator, existing) -> validator.renameColumn(oldName, newName, existing),
            changes -> changes.prepareRenameColumn(schema, table, oldName, newName));
    }

    public SchemaChangeDraft prepareDropColumn(String schema, String table, String name) {
        return prepare(ObjectKind.TABLE, schema, table, false, null,
            (validator, existing) -> validator.dropColumn(name, existing),
            changes -> changes.prepareDropColumn(schema, table, name));
    }

    public SchemaChangeDraft prepareCreateIndex(String schema, String table, Index index) {
        return prepare(ObjectKind.INDEX, schema, index == null ? "" : index.name(), true, table,
            (validator, existing) -> validator.createIndex(table, index),
            changes -> changes.prepareCreateIndex(schema, table, index));
    }

    public SchemaChangeDraft prepareDropIndex(String schema, String index) {
        return prepare(ObjectKind.INDEX, schema, index, false, null,
            (validator, existing) -> {},
            changes -> changes.prepareDropIndex(schema, index));
    }

    public SchemaChangeDraft prepareCreateView(String schema, View view) {
        return prepare(ObjectKind.VIEW, schema, view == null ? "" : view.name(), true, null,
            (validator, existing) -> validator.view(view),
            changes -> changes.prepareCreateView(schema, view));
    }

    public SchemaChangeDraft prepareReplaceView(String schema, View view) {
        return prepare(ObjectKind.VIEW, schema, view == null ? "" : view.name(), false, null,
            (validator, existing) -> validator.view(view),
            changes -> changes.prepareReplaceView(schema, view));
    }

    public SchemaChangeDraft prepareDropView(String schema, String view) {
        return prepare(ObjectKind.VIEW, schema, view, false, null,
            (validator, existing) -> {},
            changes -> changes.prepareDropView(schema, view));
    }

    private SchemaChangeDraft prepare(ObjectKind kind, String schemaName, String name, boolean creating,
        @Nullable String indexOwner, BiConsumer<ChangeValidator, Table> validate,
        Function<SchemaChange, SchemaChangeDraft> prepareDraft) {
        synchronized (connection) {
            connection.checkOpen();
            var reader = adapter.schema();
            var validator = new ChangeValidator(reader::sameIdentifier);
            validator.target(schemaName, name);
            validate.accept(validator, null);
            if (adapter.readOnly()) {
                throw new UnsupportedFeatureException("Подключение открыто только для чтения");
            }

            Object revision = reader.revision();
            var schema = currentSchema(false).schemas().stream()
                .filter(item -> reader.sameIdentifier(item.name(), schemaName))
                .findFirst().orElseThrow(() -> new InvalidInputException("Укажите существующую схему"));
            checkTarget(schema, kind, name, creating);
            if (indexOwner != null) {
                checkTarget(schema, ObjectKind.TABLE, indexOwner, false);
            }
            if (!creating && kind == ObjectKind.TABLE) {
                var table = schema.tables().stream().filter(item -> reader.sameIdentifier(item.name(), name))
                    .findFirst().orElseThrow();
                validate.accept(validator, table);
            }

            var draft = prepareDraft.apply(adapter.schemaChange());
            if (!Objects.equals(revision, reader.revision())) {
                throw new ConflictException("База изменилась во время подготовки DDL");
            }
            return draft;
        }
    }

    private void checkTarget(Schema schema, ObjectKind kind, String name, boolean creating) {
        var reader = adapter.schema();
        boolean exists = switch (kind) {
            case TABLE -> schema.tables().stream().anyMatch(table -> reader.sameIdentifier(table.name(), name));
            case VIEW -> schema.views().stream().anyMatch(view -> reader.sameIdentifier(view.name(), name));
            case INDEX -> schema.tables().stream().flatMap(table -> table.indexes().stream())
                .anyMatch(index -> reader.sameIdentifier(index.name(), name));
            case TRIGGER -> throw new IllegalArgumentException("Для триггеров нет операций изменения");
        };
        if (creating && exists) {
            throw new ConflictException("Объект с таким именем уже существует");
        }
        if (!creating && !exists) {
            throw new ResourceNotFoundException("Объект схемы не найден");
        }
    }

    public void applyChange(SchemaChangeDraft draft) {
        synchronized (connection) {
            connection.checkOpen();
            adapter.schemaChange().apply(draft);
        }
    }

    public String exportDdl() {
        synchronized (connection) {
            connection.checkOpen();
            return adapter.ddlExporter().export(currentSchema(false));
        }
    }

    public void saveDdl(Path target, String ddl) {
        textFiles.writeText(target, ddl);
    }
}
