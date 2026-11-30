package org.databasebrowser.core.domain.change.request;

public enum ChangeKind {
    CREATE_TABLE,
    DROP_TABLE,
    ADD_COLUMN,
    ALTER_COLUMN,
    DROP_COLUMN,
    ADD_CONSTRAINT,
    DROP_CONSTRAINT,
    CREATE_INDEX,
    DROP_INDEX,
    CREATE_VIEW,
    ALTER_VIEW,
    DROP_VIEW
}
