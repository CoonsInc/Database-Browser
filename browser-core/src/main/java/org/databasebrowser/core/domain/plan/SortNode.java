package org.databasebrowser.core.domain.plan;

import java.util.List;
import java.util.Objects;

public record SortNode(String raw, List<PlanNode> children) implements PlanNode {
    public SortNode {
        Objects.requireNonNull(raw);
        children = List.copyOf(children);
    }
}
