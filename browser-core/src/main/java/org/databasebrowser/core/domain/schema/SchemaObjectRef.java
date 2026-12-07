package org.databasebrowser.core.domain.schema;

public record SchemaObjectRef(String schema, ObjectKind kind, String name) {}
