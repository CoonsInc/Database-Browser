package org.databasebrowser.core.domain.schema;

import org.databasebrowser.core.domain.id.ObjectId;

public sealed interface SchemaObject permits Table, Index, View, Trigger {
    ObjectId id();

    QualifiedName name();

    Definition definition();
}
