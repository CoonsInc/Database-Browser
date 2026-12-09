package org.databasebrowser.core.domain;

import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

public record View(String name, String query, List<String> columns, List<Trigger> triggers,
    @Nullable String sourceSql) {
    public View {
        Objects.requireNonNull(name);
        Objects.requireNonNull(query);
        columns = List.copyOf(columns);
        triggers = List.copyOf(triggers);
    }
}
