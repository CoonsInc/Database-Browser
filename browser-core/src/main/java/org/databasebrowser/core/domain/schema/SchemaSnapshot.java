package org.databasebrowser.core.domain.schema;

import java.util.List;
import org.databasebrowser.core.domain.id.AdapterId;
import org.databasebrowser.core.domain.id.SessionId;

/** Согласованный снимок схемы с непрозрачной меткой версии. */
public record SchemaSnapshot(SessionId session, AdapterId dialect, String stateToken,
    List<QualifiedName> namespaces, List<SchemaObject> objects, Dependencies dependencies) {
    public SchemaSnapshot {
        namespaces = List.copyOf(namespaces);
        objects = List.copyOf(objects);
    }
}
