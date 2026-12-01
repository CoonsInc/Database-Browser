package org.databasebrowser.core.domain.constraints;

public interface ConstraintKind {
    String type();

    default boolean primaryKey() {
        return false;
    }
}
