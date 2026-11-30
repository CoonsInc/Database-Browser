package org.databasebrowser.core.domain.schema;

import java.util.List;

public record Dependencies(List<Dependency> edges, boolean complete, List<String> limitations) {
    public Dependencies {
        edges = List.copyOf(edges);
        limitations = List.copyOf(limitations);
    }
}
