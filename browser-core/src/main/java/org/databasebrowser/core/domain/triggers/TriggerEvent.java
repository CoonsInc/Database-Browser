package org.databasebrowser.core.domain.triggers;

import java.util.List;

public interface TriggerEvent {

    TriggerEventKind kind();

    List<String> columns();

    default String type() {
        return kind().type();
    }
}
