package org.databasebrowser.core.port.schema;

import java.util.UUID;

public record SchemaObjectRef(UUID sessionId, String schema, ObjectKind kind, String name) {}
