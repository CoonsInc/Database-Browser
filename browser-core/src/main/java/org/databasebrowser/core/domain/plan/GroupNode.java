package org.databasebrowser.core.domain.plan;

import java.util.List;
import java.util.Objects;

public record GroupNode(String raw, List<PlanNode> children) implements PlanNode {
    public GroupNode {
        Objects.requireNonNull(raw);
        children = List.copyOf(children);
    }
}
