package org.databasebrowser.core.domain;

import java.util.Objects;
import org.databasebrowser.core.domain.triggers.TriggerEvent;
import org.databasebrowser.core.domain.triggers.TriggerTiming;
import org.jspecify.annotations.Nullable;

public record Trigger(String name, String sourceSchema, TriggerTiming timing, TriggerEvent event,
    @Nullable String whenExpression, String body, @Nullable String sourceSql) {
    public Trigger {
        Objects.requireNonNull(name);
        Objects.requireNonNull(sourceSchema);
        Objects.requireNonNull(timing);
        Objects.requireNonNull(event);
        Objects.requireNonNull(body);
    }
}
