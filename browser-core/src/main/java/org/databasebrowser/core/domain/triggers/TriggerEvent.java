package org.databasebrowser.core.domain.triggers;

import java.util.List;

public interface TriggerEvent {
    String type();

    default List<String> columns() {
        return List.of();
    }
}
