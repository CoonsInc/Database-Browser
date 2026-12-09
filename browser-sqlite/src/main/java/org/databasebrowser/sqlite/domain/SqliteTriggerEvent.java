package org.databasebrowser.sqlite.domain;

import java.util.List;
import org.databasebrowser.core.domain.triggers.TriggerEvent;

public record SqliteTriggerEvent(String type, List<String> columns) implements TriggerEvent {
    public SqliteTriggerEvent {
        columns = List.copyOf(columns);
    }
}
