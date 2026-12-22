package org.databasebrowser.sqlite.domain.triggers;

import java.util.List;
import java.util.Objects;

import org.databasebrowser.core.domain.triggers.TriggerEvent;
import org.databasebrowser.core.domain.triggers.TriggerEventKind;

public record SqliteTriggerEvent(Kind kind, List<String> columns) implements TriggerEvent {

    public enum Kind implements TriggerEventKind {

        INSERT, UPDATE, DELETE;

        @Override
        public String type() {
            return name();
        }
    }

    public SqliteTriggerEvent {
        Objects.requireNonNull(kind);
        columns = List.copyOf(columns);
    }
}
