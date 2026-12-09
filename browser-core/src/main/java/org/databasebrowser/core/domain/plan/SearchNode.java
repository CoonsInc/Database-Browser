package org.databasebrowser.core.domain.plan;

import java.util.List;
import java.util.Objects;
import org.databasebrowser.core.domain.plan.detail.AccessPath;

public record SearchNode(String source, AccessPath accessPath, String condition,
    String raw, List<PlanNode> children) implements PlanNode {
    public SearchNode {
        Objects.requireNonNull(source);
        Objects.requireNonNull(accessPath);
        Objects.requireNonNull(condition);
        Objects.requireNonNull(raw);
        children = List.copyOf(children);
    }
}
