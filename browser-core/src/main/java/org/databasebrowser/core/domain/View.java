package org.databasebrowser.core.domain;

import java.util.List;

public record View(String name, String query, List<String> columns, List<Trigger> triggers) {
    public View {
        if (name == null || name.isBlank() || query == null || query.isBlank())
            throw new IllegalArgumentException("view");
        columns = List.copyOf(columns);
        triggers = List.copyOf(triggers);
    }
}
