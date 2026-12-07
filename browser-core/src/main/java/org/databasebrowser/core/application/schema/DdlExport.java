package org.databasebrowser.core.application.schema;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Schema;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.Trigger;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.schema.ObjectKind;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;
import org.databasebrowser.core.port.DdlExporter;

final class DdlExport {
    private DdlExport() {}

    static DdlPreview preview(UUID session, Database snapshot, SchemaCatalog catalog, DdlExporter exporter,
        Collection<SchemaObjectRef> selection, boolean includeDependencies) {
        Set<SchemaObjectRef> selected = new LinkedHashSet<>();
        selection.forEach(object -> selected.add(catalog.require(object).object()));

        var queue = new ArrayDeque<>(selected);
        Set<String> warnings = new LinkedHashSet<>();
        while (!queue.isEmpty()) {
            var object = queue.removeFirst();
            if (catalog.require(object).sql() == null && object.kind() != ObjectKind.INDEX) {
                warnings.add("Нет исходного определения " + display(object));
            }
            if (SchemaCatalog.hasSqlReferences(object)) {
                warnings.add("Проверьте SQL-зависимости " + display(object));
            }
            for (var required : catalog.requires(object)) {
                if (selected.contains(required)) {
                    continue;
                }
                if (includeDependencies && catalog.find(required) != null) {
                    selected.add(required);
                    queue.addLast(required);
                } else {
                    warnings.add("Требуется " + display(required));
                }
            }
        }

        Database filtered = filter(session, snapshot, selected);
        warnings.addAll(exporter.warnings(filtered));
        return new DdlPreview(exporter.export(filtered), List.copyOf(warnings), warnings.isEmpty());
    }

    private static Database filter(UUID session, Database snapshot, Set<SchemaObjectRef> selected) {
        return new Database(snapshot.schemas().stream().map(schema -> new Schema(schema.name(),
            schema.tables().stream().map(table -> filteredTable(session, schema, table, selected))
                .filter(table -> table.sourceSql() != null || !table.indexes().isEmpty() || !table.triggers().isEmpty())
                .toList(),
            schema.views().stream().map(view -> filteredView(session, schema, view, selected))
                .filter(view -> view.sourceSql() != null || !view.triggers().isEmpty()).toList(),
            schema.unattachedTriggers().stream().filter(trigger -> selectedTrigger(session, trigger, selected)).toList()))
            .filter(schema -> !schema.tables().isEmpty() || !schema.views().isEmpty() || !schema.unattachedTriggers().isEmpty())
            .toList());
    }

    private static Table filteredTable(UUID session, Schema schema, Table table, Set<SchemaObjectRef> selected) {
        boolean include = selected.contains(new SchemaObjectRef(session, schema.name(), ObjectKind.TABLE, table.name()));
        return new Table(table.name(), table.columns(), table.constraints(),
            table.triggers().stream().filter(trigger -> selectedTrigger(session, trigger, selected)).toList(),
            table.indexes().stream().filter(index ->
                selected.contains(new SchemaObjectRef(session, schema.name(), ObjectKind.INDEX, index.name()))).toList(),
            include ? table.sourceSql() : null);
    }

    private static View filteredView(UUID session, Schema schema, View view, Set<SchemaObjectRef> selected) {
        boolean include = selected.contains(new SchemaObjectRef(session, schema.name(), ObjectKind.VIEW, view.name()));
        return new View(view.name(), view.query(), view.columns(),
            view.triggers().stream().filter(trigger -> selectedTrigger(session, trigger, selected)).toList(),
            include ? view.sourceSql() : null);
    }

    private static boolean selectedTrigger(UUID session, Trigger trigger, Set<SchemaObjectRef> selected) {
        return selected.contains(new SchemaObjectRef(session, trigger.sourceSchema(), ObjectKind.TRIGGER, trigger.name()));
    }

    private static String display(SchemaObjectRef object) {
        return object.schema() + "." + object.name();
    }
}
