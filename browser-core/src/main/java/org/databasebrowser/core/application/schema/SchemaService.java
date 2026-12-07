package org.databasebrowser.core.application.schema;

import static org.databasebrowser.core.application.AdapterCalls.run;

import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.databasebrowser.core.application.ChangeValidator;
import org.databasebrowser.core.application.session.SessionUseCases;
import org.databasebrowser.core.domain.ChangePlan;
import org.databasebrowser.core.domain.DataType;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.columns.GeneratedMode;
import org.databasebrowser.core.domain.constraints.ConstraintKind;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.ResourceNotFoundException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.core.domain.error.WrongSessionException;
import org.databasebrowser.core.domain.schema.ObjectKind;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;
import org.databasebrowser.core.domain.schema.change.ChangeKind;
import org.databasebrowser.core.domain.schema.change.IndexEdit;
import org.databasebrowser.core.domain.schema.change.SchemaEdit;
import org.databasebrowser.core.domain.schema.change.TableEdit;
import org.databasebrowser.core.domain.triggers.TriggerEvent;
import org.databasebrowser.core.domain.triggers.TriggerTiming;
import org.databasebrowser.core.port.AdapterProvider;
import org.databasebrowser.core.port.TextFilePort;

public final class SchemaService {
    private final SessionUseCases session;
    private final AdapterProvider adapter;
    private final TextFilePort textFiles;
    private final Map<UUID, Runnable> plans = new HashMap<>();
    private final Set<UUID> consumed = new HashSet<>();

    public SchemaService(SessionUseCases session, AdapterProvider adapter, TextFilePort textFiles) {
        this.session = session;
        this.adapter = adapter;
        this.textFiles = textFiles;
    }

    public boolean canCreateTable() {
        return session.capabilities().changes().contains(ChangeKind.CREATE_TABLE);
    }

    public List<DataType> availableTypes() {
        return session.work(() -> List.copyOf(adapter.vocabluary().availableDataType()));
    }

    public List<ConstraintKind> availableConstraintKinds() {
        return session.work(() -> List.copyOf(adapter.vocabluary().availableConstraintKind()));
    }

    public Optional<ConstraintKind> primaryKeyKind() {
        return session.work(() -> adapter.vocabluary().availableConstraintKind().stream()
            .filter(ConstraintKind::primaryKey).findFirst());
    }

    public List<GeneratedMode> availableGeneratedModes() {
        return session.work(() -> List.copyOf(adapter.vocabluary().availableGeneratedMode()));
    }

    public List<TriggerEvent> availableTriggerEvents() {
        return session.work(() -> List.copyOf(adapter.vocabluary().availableTriggerEvent()));
    }

    public List<TriggerTiming> availableTriggerTimings() {
        return session.work(() -> List.copyOf(adapter.vocabluary().availableTriggerTiming()));
    }

    public Database readSchema() {
        return session.work(() -> adapter.schema().read());
    }

    public List<ObjectDefinition> definitions() {
        return session.work(() -> catalog(adapter.schema().read()).definitions());
    }

    public ObjectDefinition readObjectDefinition(SchemaObjectRef object) {
        checkOwner(object);
        return session.work(() -> catalog(adapter.schema().read()).require(object));
    }

    public Dependencies findDependencies(SchemaObjectRef object) {
        checkOwner(object);
        return session.work(() -> catalog(adapter.schema().read()).dependencies(object));
    }

    public Preparation prepareCreateTable(Table table) {
        return session.work(() -> {
            String namespace = adapter.schema().defaultSchema();
            var ref = new SchemaObjectRef(session.id(), namespace, ObjectKind.TABLE, table == null ? "" : table.name());
            return prepare(new TableEdit(ChangeKind.CREATE_TABLE, ref, table));
        });
    }

    public Preparation prepareChange(SchemaEdit edit) {
        return session.work(() -> prepare(edit));
    }

    private Preparation prepare(SchemaEdit edit) {
        var reader = adapter.schema();
        var validator = new ChangeValidator(reader::sameIdentifier);
        var problems = validator.validate(edit, null);
        if (edit != null && edit.target() != null) {
            checkOwner(edit.target());
        }
        if (!problems.isEmpty()) {
            return new Preparation(Optional.empty(), new ChangePlan(List.of()), problems);
        }
        if (!adapter.capabilities().changes().contains(edit.kind())) {
            throw new UnsupportedFeatureException("Адаптер не поддерживает это изменение");
        }

        Object revision = reader.revision();
        Database snapshot = reader.read();
        var catalog = catalog(snapshot);
        checkTarget(edit, snapshot, catalog);
        Table existing = catalog.table(snapshot, edit.target());
        if (existing != null && edit.kind() != ChangeKind.CREATE_TABLE) {
            problems = validator.validate(edit, existing);
            if (!problems.isEmpty()) {
                return new Preparation(Optional.empty(), new ChangePlan(List.of()), problems);
            }
        }

        var changes = adapter.schemaChange();
        var plan = changes.prepare(edit);
        if (!Objects.equals(revision, reader.revision())) {
            throw new ConflictException("База изменилась во время подготовки плана");
        }
        Optional<UUID> id = Optional.empty();
        if (!plan.blocked()) {
            UUID key = session.newId();
            plans.put(key, () -> changes.apply(plan, revision));
            id = Optional.of(key);
        }
        return new Preparation(id, plan, List.of());
    }

    private void checkTarget(SchemaEdit edit, Database snapshot, SchemaCatalog catalog) {
        var target = edit.target();
        ObjectKind expected = switch (edit.kind()) {
            case CREATE_INDEX, DROP_INDEX -> ObjectKind.INDEX;
            case CREATE_VIEW, ALTER_VIEW, DROP_VIEW -> ObjectKind.VIEW;
            default -> ObjectKind.TABLE;
        };
        var reader = adapter.schema();
        if (target.kind() != expected
            || snapshot.schemas().stream().noneMatch(schema -> reader.sameIdentifier(schema.name(), target.schema()))) {
            throw new InvalidInputException("Укажите существующую схему и подходящий вид объекта");
        }

        if (edit.kind() == ChangeKind.CREATE_TABLE || edit.kind() == ChangeKind.CREATE_VIEW
            || edit.kind() == ChangeKind.CREATE_INDEX) {
            if (catalog.find(target) != null) {
                throw new ConflictException("Объект с таким именем уже существует");
            }
            if (edit instanceof IndexEdit index) {
                catalog.require(new SchemaObjectRef(session.id(), target.schema(), ObjectKind.TABLE, index.tableName()));
            }
        } else if (!catalog.require(target).editable()) {
            throw new UnsupportedFeatureException("Определение объекта недоступно для редактирования");
        }
    }

    public void discardPlan(UUID id) {
        session.work(() -> {
            session.checkOwner(id);
            if (plans.remove(id) != null) {
                consumed.add(id);
            }
            return null;
        });
    }

    public void applyChange(UUID id) {
        session.work(() -> {
            session.checkOwner(id);
            var apply = plans.remove(id);
            if (apply == null) {
                String message = "Подготовьте новый план изменения";
                if (consumed.contains(id)) {
                    throw new ConflictException(message);
                }
                throw new ResourceNotFoundException(message);
            }
            consumed.add(id);
            apply.run();
            return null;
        });
    }

    public DdlPreview previewDdl() {
        return session.work(() -> {
            var database = adapter.schema().read();
            var catalog = catalog(database);
            return DdlExport.preview(session.id(), database, catalog, adapter.ddlExporter(),
                catalog.definitions().stream().map(ObjectDefinition::object).toList(), false);
        });
    }

    public DdlPreview previewDdl(Collection<SchemaObjectRef> objects, boolean includeDependencies) {
        var selection = List.copyOf(objects);
        selection.forEach(this::checkOwner);
        return session.work(() -> {
            var database = adapter.schema().read();
            return DdlExport.preview(session.id(), database, catalog(database), adapter.ddlExporter(),
                selection, includeDependencies);
        });
    }

    public void saveDdlPreview(Path target, DdlPreview preview) {
        run(() -> textFiles.writeText(target, preview.sql()));
    }

    public void clearPlans() {
        plans.clear();
        consumed.clear();
    }

    private SchemaCatalog catalog(Database snapshot) {
        return new SchemaCatalog(session.id(), adapter.schema(), snapshot);
    }

    private void checkOwner(SchemaObjectRef object) {
        if (object == null) {
            throw new InvalidInputException("Укажите объект схемы");
        }
        if (!session.id().equals(object.sessionId())) {
            throw new WrongSessionException("Объект принадлежит другому подключению");
        }
    }
}
