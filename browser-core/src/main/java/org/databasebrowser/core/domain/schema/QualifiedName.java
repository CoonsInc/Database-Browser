package org.databasebrowser.core.domain.schema;

import java.util.Optional;

public record QualifiedName(Optional<String> catalog, Optional<String> namespace, String name) {
}
