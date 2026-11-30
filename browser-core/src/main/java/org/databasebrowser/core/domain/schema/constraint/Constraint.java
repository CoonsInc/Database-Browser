package org.databasebrowser.core.domain.schema.constraint;

import java.util.Optional;

public sealed interface Constraint permits PrimaryKey, ForeignKey, Unique, Check {
    Optional<String> name();
}
