package org.databasebrowser.sqlite.domain.triggers;

import org.databasebrowser.core.domain.triggers.TriggerTiming;

public enum SqliteTriggerTiming implements TriggerTiming {

    BEFORE, AFTER, INSTEAD_OF;

    @Override
    public String type() {
        return this == INSTEAD_OF ? "INSTEAD OF" : name();
    }
}
