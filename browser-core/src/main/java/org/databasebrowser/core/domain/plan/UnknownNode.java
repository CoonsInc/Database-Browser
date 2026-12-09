package org.databasebrowser.core.domain.plan;

import java.util.List;
import java.util.Objects;

public record UnknownNode(String raw, List<PlanNode> children) implements PlanNode {
    public UnknownNode {
        Objects.requireNonNull(raw);
        children = List.copyOf(children);
    }
}
