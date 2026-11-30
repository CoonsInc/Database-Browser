package org.databasebrowser.core.domain.schema;

import java.util.Optional;
import org.databasebrowser.core.domain.id.ObjectId;

public record Dependency(ObjectId prerequisite, ObjectId dependent, Optional<String> kind) {}
