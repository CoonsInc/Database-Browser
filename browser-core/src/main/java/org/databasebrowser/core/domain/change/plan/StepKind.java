package org.databasebrowser.core.domain.change.plan;

public enum StepKind {
    SQL,
    DATA_CHECK,
    COPY_DATA,
    CONNECTION_CONFIGURATION,
    RESTORE_OBJECTS,
    OTHER
}
