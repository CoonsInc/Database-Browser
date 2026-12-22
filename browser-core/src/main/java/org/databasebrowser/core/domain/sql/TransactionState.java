package org.databasebrowser.core.domain.sql;

public enum TransactionState {
    AUTO_COMMIT,
    MANUAL_IDLE,
    MANUAL_ACTIVE,
    UNKNOWN
}
