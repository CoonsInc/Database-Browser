package org.databasebrowser.core.port;

import org.databasebrowser.core.domain.id.ObjectId;
import org.databasebrowser.core.domain.id.SessionId;
import org.databasebrowser.core.domain.schema.Definition;
import org.databasebrowser.core.domain.schema.Dependencies;
import org.databasebrowser.core.domain.schema.SchemaSnapshot;

public interface SchemaReaderPort {
    SchemaSnapshot readSchema(SessionId sessionId);

    Definition readObjectDefinition(SessionId sessionId, ObjectId objectId);

    Dependencies findDependencies(SessionId sessionId, ObjectId objectId);
}
