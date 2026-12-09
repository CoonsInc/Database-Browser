package org.databasebrowser.core.domain.plan;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.databasebrowser.core.domain.plan.detail.PlanMethod;

public record GroupNode(Optional<PlanMethod> method, String raw, List<PlanNode> children) implements PlanNode {
    public GroupNode {
        Objects.requireNonNull(method);
        Objects.requireNonNull(raw);
        children = List.copyOf(children);
    }
}
