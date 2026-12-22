package org.databasebrowser.core.application.services;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Function;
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
import org.databasebrowser.core.port.SchemaChange;
import org.databasebrowser.core.port.TextFilePort;
import org.jspecify.annotations.Nullable;

public final class SchemaService {
    private final DatabaseSession session;
    private final TextFilePort textFiles;
    private @Nullable Database snapshot;
    private @Nullable Object structureVersion;

    public SchemaService(DatabaseSession session, TextFilePort textFiles) {
        this.session = session;
        this.textFiles = textFiles;
    }

    public Database readSchema() {
        return session.execute(adapter -> readCurrentSchema(adapter, false));
    }

    public Database refreshSchema() {
        return session.execute(adapter -> readCurrentSchema(adapter, true));
    }

    private Database readCurrentSchema(AdapterProvider adapter, boolean refresh) {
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
        return session.execute(adapter ->
            new SchemaCatalog(adapter.schema(), readCurrentSchema(adapter, false)).dependencies(object));
    }

    public String exportDdl() {
        return session.execute(adapter -> adapter.ddlExporter().export(readCurrentSchema(adapter, false)));
    }

    public void saveDdl(Path target, String ddl) {
        textFiles.writeText(target, ddl);
    }

    private SchemaChangeDraft prepareChange(AdapterProvider adapter,
        BiConsumer<ChangeValidator, Database> validate, Function<SchemaChange, SchemaChangeDraft> prepare) {
        if (adapter.readOnly()) {
            throw new UnsupportedFeatureException("Подключение открыто только для чтения");
        }
        var current = readCurrentSchema(adapter, false);
        var validator = new ChangeValidator(adapter.schema()::sameIdentifier);
        validate.accept(validator, current);
        var draft = prepare.apply(adapter.schemaChange().forSnapshot(current));
        var reader = adapter.schema();
        if (!Objects.equals(structureVersion, reader.getSchemaVersion())
            || !Objects.equals(draft.revision(), reader.getDatabaseVersion())) {
            throw new ConflictException("База изменилась во время подготовки DDL");
        }
        if (validator.warnings().isEmpty()) {
            return draft;
        }
        var warnings = new ArrayList<>(draft.warnings());
        warnings.addAll(validator.warnings());
        return new SchemaChangeDraft(draft.ddl(), warnings, draft.errors(), draft.revision(),
            draft.verification(), draft.failure());
    }

    public SchemaChangeDraft prepareCreateTable(Table table) {
        return session.execute(adapter -> prepareCreateTable(adapter, adapter.schema().defaultSchema(), table));
    }

    public SchemaChangeDraft prepareCreateTable(String schema, Table table) {
        return session.execute(adapter -> prepareCreateTable(adapter, schema, table));
    }

    private SchemaChangeDraft prepareCreateTable(AdapterProvider adapter, String schema, Table table) {
        return prepareChange(adapter,
            (validator, db) -> validator.validateCreateTable(db, schema, table),
            change -> change.prepareCreateTable(schema, table));
    }

    public SchemaChangeDraft prepareDropTable(String schema, String table) {
        return session.execute(adapter -> prepareChange(adapter,
            (validator, db) -> validator.validateDropTable(db, schema, table),
            change -> change.prepareDropTable(schema, table)));
    }

    public SchemaChangeDraft prepareAddColumn(String schema, String table, Column column) {
        return session.execute(adapter -> prepareChange(adapter,
            (validator, db) -> validator.validateAddColumn(db, schema, table, column),
            change -> change.prepareAddColumn(schema, table, column)));
    }

    public SchemaChangeDraft prepareAlterColumn(String schema, String table, String columnName, Column updated) {
        return session.execute(adapter -> prepareChange(adapter,
            (validator, db) -> validator.validateAlterColumn(db, schema, table, columnName, updated),
            change -> change.prepareAlterColumn(schema, table, columnName, updated)));
    }

    public SchemaChangeDraft prepareRenameColumn(String schema, String table, String oldName, String newName) {
        return session.execute(adapter -> prepareChange(adapter,
            (validator, db) -> validator.validateRenameColumn(db, schema, table, oldName, newName),
            change -> change.prepareRenameColumn(schema, table, oldName, newName)));
    }

    public SchemaChangeDraft prepareDropColumn(String schema, String table, String name) {
        return session.execute(adapter -> prepareChange(adapter,
            (validator, db) -> validator.validateDropColumn(db, schema, table, name),
            change -> change.prepareDropColumn(schema, table, name)));
    }

    public SchemaChangeDraft prepareAddConstraint(String schema, String table, Constraint constraint) {
        return session.execute(adapter -> prepareChange(adapter,
            (validator, db) -> validator.validateAddConstraint(db, schema, table, constraint),
            change -> change.prepareAddConstraint(schema, table, constraint)));
    }

    /** Таблица должна быть взята из текущего снимка, полученного через readSchema или refreshSchema. */
    public SchemaChangeDraft prepareDropConstraint(String schema, Table table, int constraintIndex) {
        return session.execute(adapter -> prepareChange(adapter,
            (validator, db) -> validator.validateDropConstraint(db, schema, table, constraintIndex),
            change -> change.prepareDropConstraint(schema, table, constraintIndex)));
    }

    public SchemaChangeDraft prepareCreateIndex(String schema, String table, Index index) {
        return session.execute(adapter -> prepareChange(adapter,
            (validator, db) -> validator.validateCreateIndex(db, schema, table, index),
            change -> change.prepareCreateIndex(schema, table, index)));
    }

    public SchemaChangeDraft prepareDropIndex(String schema, String index) {
        return session.execute(adapter -> prepareChange(adapter,
            (validator, db) -> validator.validateDropIndex(db, schema, index),
            change -> change.prepareDropIndex(schema, index)));
    }

    public SchemaChangeDraft prepareCreateView(String schema, View view) {
        return session.execute(adapter -> prepareChange(adapter,
            (validator, db) -> validator.validateCreateView(db, schema, view),
            change -> change.prepareCreateView(schema, view)));
    }

    public SchemaChangeDraft prepareReplaceView(String schema, View view) {
        return session.execute(adapter -> prepareChange(adapter,
            (validator, db) -> validator.validateReplaceView(db, schema, view),
            change -> change.prepareReplaceView(schema, view)));
    }

    public SchemaChangeDraft prepareDropView(String schema, String view) {
        return session.execute(adapter -> prepareChange(adapter,
            (validator, db) -> validator.validateDropView(db, schema, view),
            change -> change.prepareDropView(schema, view)));
    }

    public void applyChange(SchemaChangeDraft draft) {
        session.run(adapter -> {
            session.requireNoTransaction("Сначала зафиксируйте или откатите изменения данных");
            adapter.schemaChange().apply(draft);
        });
    }
}
