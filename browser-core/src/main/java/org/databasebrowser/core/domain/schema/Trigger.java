package org.databasebrowser.core.domain.schema;

import org.databasebrowser.core.domain.id.ObjectId;

public record Trigger(ObjectId id, QualifiedName name, ObjectId owner, Definition definition)
    implements SchemaObject {}
