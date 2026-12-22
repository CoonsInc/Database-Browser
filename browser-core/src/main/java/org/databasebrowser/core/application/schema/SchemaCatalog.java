package org.databasebrowser.core.application.schema;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
    private final Set<SchemaObjectRef> objects = new LinkedHashSet<>();
    private final Map<SchemaObjectRef, List<SchemaObjectRef>> sqlReferences;
    private final Map<SchemaObjectRef, List<SchemaObjectRef>> knownDependencies = new LinkedHashMap<>();

    public SchemaCatalog(SchemaReader reader, Database database) {
        this.reader = reader;
        this.sqlReferences = database.sqlReferences();

        for (var schema : database.schemas()) {
            for (var table : schema.tables()) {
                var owner = define(schema.name(), ObjectKind.TABLE, table.name());
                for (var index : table.indexes()) {
                    dependsOn(define(schema.name(), ObjectKind.INDEX, index.name()), owner);
                }
                table.triggers().forEach(trigger -> dependsOn(trigger(trigger), owner));
            }
            for (var view : schema.views()) {
                var owner = define(schema.name(), ObjectKind.VIEW, view.name());
                view.triggers().forEach(trigger -> dependsOn(trigger(trigger), owner));
            }
            schema.unattachedTriggers().forEach(this::trigger);
        }

        for (var schema : database.schemas()) {
            for (var table : schema.tables()) {
                var owner = ref(schema.name(), ObjectKind.TABLE, table.name());
                for (var constraint : table.constraints()) {
                    if (constraint.kind().detail() instanceof ReferenceDetail foreignKey) {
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
            throw new ResourceNotFoundException("Объект " + object.schema() + "." + object.name()
                + " не найден. Проверьте имя и вид объекта");
        }
        return definition;
    }

    private @Nullable SchemaObjectRef find(SchemaObjectRef object) {
        return objects.stream().filter(entry -> sameObject(entry, object))
            .findFirst().orElse(null);
    }

    private List<SchemaObjectRef> requires(SchemaObjectRef object) {
        var direct = new LinkedHashSet<>(knownDependencies.getOrDefault(object, List.of()));
        direct.addAll(sqlReferences.getOrDefault(object, List.of()));
        direct.remove(object);
        return List.copyOf(direct);
    }

    public Dependencies dependencies(SchemaObjectRef object) {
        var canonical = require(object);
        var usedBy = objects.stream()
            .filter(other -> requires(other).stream().anyMatch(target -> sameObject(target, canonical))).toList();
        return new Dependencies(requires(canonical), usedBy);
    }

    private boolean sameObject(SchemaObjectRef candidate, SchemaObjectRef object) {
        return candidate.kind() == object.kind() && reader.sameIdentifier(candidate.schema(), object.schema())
            && reader.sameIdentifier(candidate.name(), object.name());
    }

    private SchemaObjectRef trigger(Trigger trigger) {
        return define(trigger.sourceSchema(), ObjectKind.TRIGGER, trigger.name());
    }

    private SchemaObjectRef define(String schema, ObjectKind kind, String name) {
        var object = ref(schema, kind, name);
        objects.add(object);
        return object;
    }

    private SchemaObjectRef ref(String schema, ObjectKind kind, String name) {
        return new SchemaObjectRef(schema, kind, name);
    }

    private void dependsOn(SchemaObjectRef object, SchemaObjectRef required) {
        knownDependencies.computeIfAbsent(object, ignored -> new ArrayList<>()).add(required);
    }
}
