package org.databasebrowser.sqlite.domain;

import org.databasebrowser.core.domain.constraints.ConstraintKind;

public enum SqliteConstraintKind implements ConstraintKind {
    PRIMARY_KEY, UNIQUE, CHECK, FOREIGN_KEY;

    @Override
    public String type() {
        return name().replace('_', ' ');
    }

    @Override
    public boolean primaryKey() {
        return this == PRIMARY_KEY;
    }
}
