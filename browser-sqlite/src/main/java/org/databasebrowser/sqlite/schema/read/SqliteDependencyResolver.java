package org.databasebrowser.sqlite.schema.read;

import static org.databasebrowser.sqlite.schema.read.SqliteSchemaCatalog.MAIN;
import static org.databasebrowser.sqlite.schema.read.SqliteSchemaCatalog.TEMP;
import static org.databasebrowser.sqlite.sql.SqliteIdentifiers.sameIdentifier;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.databasebrowser.core.domain.schema.ObjectKind;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaCatalog.Definition;
import org.databasebrowser.sqlite.sql.SqliteIdentifiers;
import org.databasebrowser.sqlite.sql.SqliteTokenizer;
import org.databasebrowser.sqlite.sql.SqliteTokenizer.Token;

final class SqliteDependencyResolver {

    private SqliteDependencyResolver() {}

    static Map<SchemaObjectRef, List<SchemaObjectRef>> resolve(List<Definition> entries,
        List<Definition> relations) {
        var candidates = relations.stream().map(Definition::reference).toList();
        var references = new HashMap<SchemaObjectRef, List<SchemaObjectRef>>();

        for (var entry : entries) {
            String sql = entry.sql();

            if (sql == null || (entry.kind() != ObjectKind.VIEW && entry.kind() != ObjectKind.TRIGGER)) {
                continue;
            }

            var object = entry.reference();
            var targets = findSqlReferences(object, sql, candidates);

            if (!targets.isEmpty()) {
                references.put(object, targets);
            }
        }

        return references;
    }

    private static List<SchemaObjectRef> findSqlReferences(SchemaObjectRef object, String sourceSql,
        List<SchemaObjectRef> candidates) {
        String keyword = object.kind() == ObjectKind.VIEW ? "AS" : "BEGIN";
        String body = SqliteTokenizer.afterKeyword(sourceSql, keyword).orElse("");
        var tokens = SqliteTokenizer.tokens(body);
        var found = new LinkedHashSet<SchemaObjectRef>();

        for (int i = 1; i < tokens.size(); i++) {
            var previous = tokens.get(i - 1);

            if (!previous.is("FROM") && !previous.is("JOIN") && !previous.is("INTO") && !previous.is("UPDATE")) {
                continue;
            }

            var token = tokens.get(i);
            String name = SqliteIdentifiers.identifier(body, token);
            String namespace = object.schema();
            boolean qualified = Token.is(tokens, i + 1, ".");

            if (qualified && i + 2 < tokens.size()) {
                namespace = name;
                name = SqliteIdentifiers.identifier(body, tokens.get(i + 2));
            }

            if (name != null && namespace != null) {
                var relation = resolveRelation(candidates, namespace, name);

                if (relation.isEmpty() && !qualified && sameIdentifier(namespace, TEMP)) {
                    relation = resolveRelation(candidates, MAIN, name);
                }

                relation.ifPresent(found::add);
            }
        }

        return List.copyOf(found);
    }

    private static Optional<SchemaObjectRef> resolveRelation(List<SchemaObjectRef> relations,
        String schema, String name) {
        return relations.stream()
            .filter(candidate -> sameIdentifier(candidate.schema(), schema) && sameIdentifier(candidate.name(), name))
            .findFirst();
    }
}
