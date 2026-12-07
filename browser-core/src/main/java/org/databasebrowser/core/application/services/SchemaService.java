package org.databasebrowser.core.application.services;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.databasebrowser.core.application.DatabaseServices;
import org.databasebrowser.core.application.schema.ChangeValidator;
import org.databasebrowser.core.application.schema.DdlExport;
import org.databasebrowser.core.application.schema.DdlPreview;
import org.databasebrowser.core.application.schema.Dependencies;
import org.databasebrowser.core.application.schema.FormProblem;
import org.databasebrowser.core.application.schema.ObjectDefinition;
import org.databasebrowser.core.application.schema.Preparation;
import org.databasebrowser.core.application.schema.SchemaCatalog;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.DataType;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Index;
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

public final class SchemaService {
    private final DatabaseServices connection;
    private final AdapterProvider adapter;
    private final TextFilePort textFiles;
    private final Map<UUID, Runnable> plans = new HashMap<>();
    private final Set<UUID> consumed = new HashSet<>();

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
            return adapter.schema().read();
        }
    }

    public List<ObjectDefinition> definitions() {
        synchronized (connection) {
            connection.checkOpen();
            return catalog(adapter.schema().read()).definitions();
        }
    }

    public ObjectDefinition readObjectDefinition(SchemaObjectRef object) {
        requireObject(object);
        synchronized (connection) {
            connection.checkOpen();
            return catalog(adapter.schema().read()).require(object);
        }
    }

    public Dependencies findDependencies(SchemaObjectRef object) {
        requireObject(object);
        synchronized (connection) {
            connection.checkOpen();
            return catalog(adapter.schema().read()).dependencies(object);
        }
    }

    public Preparation prepareCreateTable(Table table) {
        synchronized (connection) {
            connection.checkOpen();
            String namespace = adapter.schema().defaultSchema();
            var ref = new SchemaObjectRef(namespace, ObjectKind.TABLE, table == null ? "" : table.name());
            return prepareCreateTable(ref, table);
        }
    }

    public Preparation prepareCreateTable(SchemaObjectRef target, Table table) {
        synchronized (connection) {
            connection.checkOpen();
            return prepare(ObjectKind.TABLE, target, true, null, (validator, existing) -> validator.createTable(table),
                changes -> changes.prepareCreateTable(target, table));
        }
    }

    public Preparation prepareDropTable(SchemaObjectRef target) {
        synchronized (connection) {
            connection.checkOpen();
            return prepare(ObjectKind.TABLE, target, false, null, (validator, existing) -> List.of(),
                changes -> changes.prepareDropTable(target));
        }
    }

    public Preparation prepareAddColumn(SchemaObjectRef target, Column column) {
        synchronized (connection) {
            connection.checkOpen();
            return prepare(ObjectKind.TABLE, target, false, null, (validator, existing) -> validator.addColumn(column, existing),
                changes -> changes.prepareAddColumn(target, column));
        }
    }

    public Preparation prepareAlterColumn(SchemaObjectRef target, String existingName, Column column) {
        synchronized (connection) {
            connection.checkOpen();
            return prepare(ObjectKind.TABLE, target, false, null,
                (validator, existing) -> validator.alterColumn(existingName, column, existing),
                changes -> changes.prepareAlterColumn(target, existingName, column));
        }
    }

    public Preparation prepareDropColumn(SchemaObjectRef target, String name) {
        synchronized (connection) {
            connection.checkOpen();
            return prepare(ObjectKind.TABLE, target, false, null, (validator, existing) -> validator.dropColumn(name, existing),
                changes -> changes.prepareDropColumn(target, name));
        }
    }

    public Preparation prepareCreateIndex(SchemaObjectRef target, String tableName, Index index) {
        synchronized (connection) {
            connection.checkOpen();
            return prepare(ObjectKind.INDEX, target, true, tableName, (validator, existing) -> validator.createIndex(tableName, index),
                changes -> changes.prepareCreateIndex(target, tableName, index));
        }
    }

    public Preparation prepareDropIndex(SchemaObjectRef target) {
        synchronized (connection) {
            connection.checkOpen();
            return prepare(ObjectKind.INDEX, target, false, null, (validator, existing) -> List.of(),
                changes -> changes.prepareDropIndex(target));
        }
    }

    public Preparation prepareCreateView(SchemaObjectRef target, View view) {
        synchronized (connection) {
            connection.checkOpen();
            return prepare(ObjectKind.VIEW, target, true, null, (validator, existing) -> validator.view(view),
                changes -> changes.prepareCreateView(target, view));
        }
    }

    public Preparation prepareReplaceView(SchemaObjectRef target, View view) {
        synchronized (connection) {
            connection.checkOpen();
            return prepare(ObjectKind.VIEW, target, false, null, (validator, existing) -> validator.view(view),
                changes -> changes.prepareReplaceView(target, view));
        }
    }

    public Preparation prepareDropView(SchemaObjectRef target) {
        synchronized (connection) {
            connection.checkOpen();
            return prepare(ObjectKind.VIEW, target, false, null, (validator, existing) -> List.of(),
                changes -> changes.prepareDropView(target));
        }
    }

    private Preparation prepare(ObjectKind expected, SchemaObjectRef target, boolean creating, String indexOwner,
        BiFunction<ChangeValidator, Table, List<FormProblem>> validate, Function<SchemaChange, SchemaChangeDraft> preparePlan) {
        var reader = adapter.schema();
        var validator = new ChangeValidator(reader::sameIdentifier);
        List<FormProblem> problems = new ArrayList<>(validator.target(target));
        if (target != null) {
            problems.addAll(validate.apply(validator, null));
        }
        if (!problems.isEmpty()) {
            return new Preparation(Optional.empty(), new SchemaChangeDraft("", List.of(), List.of()), problems);
        }
        if (adapter.readOnly()) {
            throw new UnsupportedFeatureException("Адаптер не поддерживает это изменение");
        }

        Object revision = reader.revision();
        Database snapshot = reader.read();
        var catalog = catalog(snapshot);
        checkTarget(expected, target, creating, indexOwner, snapshot, catalog);
        Table existing = catalog.table(snapshot, target);
        if (existing != null && !creating) {
            problems = validate.apply(validator, existing);
            if (!problems.isEmpty()) {
                return new Preparation(Optional.empty(), new SchemaChangeDraft("", List.of(), List.of()), problems);
            }
        }

        var changes = adapter.schemaChange();
        var plan = preparePlan.apply(changes);
        if (!Objects.equals(revision, reader.revision())) {
            throw new ConflictException("База изменилась во время подготовки плана");
        }
        Optional<UUID> id = Optional.empty();
        if (!plan.blocked()) {
            UUID key = UUID.randomUUID();
            plans.put(key, () -> changes.apply(plan, revision));
            id = Optional.of(key);
        }
        return new Preparation(id, plan, List.of());
    }

    private void checkTarget(ObjectKind expected, SchemaObjectRef target, boolean creating, String indexOwner,
        Database snapshot, SchemaCatalog catalog) {
        var reader = adapter.schema();
        if (target.kind() != expected
            || snapshot.schemas().stream().noneMatch(schema -> reader.sameIdentifier(schema.name(), target.schema()))) {
            throw new InvalidInputException("Укажите существующую схему и подходящий вид объекта");
        }

        if (creating) {
            if (catalog.find(target) != null) {
                throw new ConflictException("Объект с таким именем уже существует");
            }
            if (indexOwner != null) {
                catalog.require(new SchemaObjectRef(target.schema(), ObjectKind.TABLE, indexOwner));
            }
        } else if (!catalog.require(target).editable()) {
            throw new UnsupportedFeatureException("Определение объекта недоступно для редактирования");
        }
    }

    public void discardPlan(UUID id) {
        synchronized (connection) {
            connection.checkOpen();
            if (plans.remove(id) != null) {
                consumed.add(id);
            } else if (!consumed.contains(id)) {
                throw new ResourceNotFoundException("План изменения не найден");
            }
        }
    }

    public void applyChange(UUID id) {
        synchronized (connection) {
            connection.checkOpen();
            var apply = plans.remove(id);
            if (apply == null) {
                if (consumed.contains(id)) {
                    throw new ConflictException("Подготовьте новый план изменения");
                }
                throw new ResourceNotFoundException("План изменения не найден");
            }
            consumed.add(id);
            apply.run();
        }
    }

    public DdlPreview previewDdl() {
        synchronized (connection) {
            connection.checkOpen();
            var database = adapter.schema().read();
            var catalog = catalog(database);
            return DdlExport.preview(database, catalog, adapter.ddlExporter(),
                catalog.definitions().stream().map(ObjectDefinition::object).toList(), false);
        }
    }

    public DdlPreview previewDdl(Collection<SchemaObjectRef> objects, boolean includeDependencies) {
        var selection = List.copyOf(objects);
        selection.forEach(this::requireObject);
        synchronized (connection) {
            connection.checkOpen();
            var database = adapter.schema().read();
            return DdlExport.preview(database, catalog(database), adapter.ddlExporter(),
                selection, includeDependencies);
        }
    }

    public void saveDdlPreview(Path target, DdlPreview preview) {
        textFiles.writeText(target, preview.sql());
    }

    public void clearPlans() {
        plans.clear();
        consumed.clear();
    }

    private SchemaCatalog catalog(Database snapshot) {
        return new SchemaCatalog(adapter.schema(), snapshot);
    }

    private void requireObject(SchemaObjectRef object) {
        if (object == null) {
            throw new InvalidInputException("Укажите объект схемы");
        }
    }
}
