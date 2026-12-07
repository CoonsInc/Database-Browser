package org.databasebrowser.core.application.schema;

import org.databasebrowser.core.domain.schema.SchemaObjectRef;
import org.jspecify.annotations.Nullable;

public record ObjectDefinition(SchemaObjectRef object, @Nullable String sql, boolean editable) {}
