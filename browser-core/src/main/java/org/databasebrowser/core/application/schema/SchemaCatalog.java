package org.databasebrowser.core.application.schema;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Trigger;
import org.databasebrowser.core.domain.constraints.ReferenceDetail;
import org.databasebrowser.core.domain.error.ResourceNotFoundException;
import org.databasebrowser.core.domain.schema.ObjectKind;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;
import org.databasebrowser.core.port.SchemaReader;
import org.jspecify.annotations.Nullable;

public final class SchemaCatalog {
    private final SchemaReader reader;
    private final Map<SchemaObjectRef, @Nullable String> definitions = new LinkedHashMap<>();
    private final Map<SchemaObjectRef, List<SchemaObjectRef>> knownDependencies = new LinkedHashMap<>();

    public SchemaCatalog(SchemaReader reader, Database database) {
        this.reader = reader;

        for (var schema : database.schemas()) {
            for (var table : schema.tables()) {
                var owner = define(schema.name(), ObjectKind.TABLE, table.name(), table.sourceSql());
                for (var index : table.indexes()) {
                    dependsOn(define(schema.name(), ObjectKind.INDEX, index.name(), index.sourceSql()), owner);
                }
                table.triggers().forEach(trigger -> dependsOn(trigger(trigger), owner));
            }
            for (var view : schema.views()) {
                var owner = define(schema.name(), ObjectKind.VIEW, view.name(), view.sourceSql());
                view.triggers().forEach(trigger -> dependsOn(trigger(trigger), owner));
            }
            schema.unattachedTriggers().forEach(this::trigger);
        }

        for (var schema : database.schemas()) {
            for (var table : schema.tables()) {
                var owner = ref(schema.name(), ObjectKind.TABLE, table.name());
                for (var constraint : table.constraints()) {
                    if (constraint.detail() instanceof ReferenceDetail foreignKey) {
                        var target = find(ref(schema.name(), ObjectKind.TABLE, foreignKey.reference()));
                        // Сохраняем ссылку и для таблицы, которой пока нет в схеме.
                        dependsOn(owner, target == null
                            ? ref(schema.name(), ObjectKind.TABLE, foreignKey.reference()) : target);
                    }
                }
            }
        }
    }

    private SchemaObjectRef require(SchemaObjectRef object) {
        var definition = find(object);
        if (definition == null) {
            throw new ResourceNotFoundException("Объект схемы не найден");
        }
        return definition;
    }

    private @Nullable SchemaObjectRef find(SchemaObjectRef object) {
        return definitions.keySet().stream().filter(entry -> sameObject(entry, object))
            .findFirst().orElse(null);
    }

    private List<SchemaObjectRef> requires(SchemaObjectRef object) {
        var direct = new LinkedHashSet<>(knownDependencies.getOrDefault(object, List.of()));
        String sql = definitions.get(object);
        if (hasSqlReferences(object) && sql != null) {
            direct.addAll(reader.references(object, sql, List.copyOf(definitions.keySet())));
        }
        direct.remove(object);
        return List.copyOf(direct);
    }

    public Dependencies dependencies(SchemaObjectRef object) {
        var canonical = require(object);
        var usedBy = definitions.keySet().stream()
            .filter(other -> requires(other).contains(canonical)).toList();
        return new Dependencies(requires(canonical), usedBy);
    }

    private static boolean hasSqlReferences(SchemaObjectRef object) {
        return object.kind() == ObjectKind.VIEW || object.kind() == ObjectKind.TRIGGER;
    }

    private boolean sameObject(SchemaObjectRef candidate, SchemaObjectRef object) {
        return candidate.kind() == object.kind() && reader.sameIdentifier(candidate.schema(), object.schema())
            && reader.sameIdentifier(candidate.name(), object.name());
    }

    private SchemaObjectRef trigger(Trigger trigger) {
        return define(trigger.sourceSchema(), ObjectKind.TRIGGER, trigger.name(), trigger.sourceSql());
    }

    private SchemaObjectRef define(String schema, ObjectKind kind, String name, String sql) {
        var object = ref(schema, kind, name);
        definitions.put(object, sql);
        return object;
    }

    private SchemaObjectRef ref(String schema, ObjectKind kind, String name) {
        return new SchemaObjectRef(schema, kind, name);
    }

    private void dependsOn(SchemaObjectRef object, SchemaObjectRef required) {
        knownDependencies.computeIfAbsent(object, ignored -> new ArrayList<>()).add(required);
    }
}
