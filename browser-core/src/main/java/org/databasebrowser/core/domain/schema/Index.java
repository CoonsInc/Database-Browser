package org.databasebrowser.core.domain.schema;

import java.util.List;
import java.util.Optional;
import org.databasebrowser.core.domain.id.ObjectId;

public record Index(ObjectId id, QualifiedName name, ObjectId table, boolean unique,
    List<IndexTerm> terms, Optional<String> predicate, Definition definition)
    implements SchemaObject {
    public Index {
        terms = List.copyOf(terms);
    }
}
