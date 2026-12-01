package org.databasebrowser.core.domain;

import org.databasebrowser.core.domain.triggers.TriggerEvent;
import org.databasebrowser.core.domain.triggers.TriggerTiming;
import org.jspecify.annotations.Nullable;

public record Trigger(String name, TriggerTiming timing, TriggerEvent event,
    @Nullable String whenExpression, String body) {
    public Trigger {
        if (name == null || name.isBlank() || timing == null || event == null
            || body == null || body.isBlank())
            throw new IllegalArgumentException("trigger");
    }
}
