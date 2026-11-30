package org.databasebrowser.core.domain.change.plan;

public enum CheckKind {
    OBJECT_EXISTS,
    NAME_COLLISION,
    NOT_NULL,
    UNIQUE,
    CONVERSION,
    FOREIGN_KEY,
    ENGINE
}
