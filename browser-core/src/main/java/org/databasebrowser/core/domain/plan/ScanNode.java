package org.databasebrowser.core.domain.plan;

import java.util.List;
import java.util.Objects;
import org.databasebrowser.core.domain.plan.detail.AccessPath;

public record ScanNode(String source, AccessPath accessPath, String raw, List<PlanNode> children) implements PlanNode {
    public ScanNode {
        Objects.requireNonNull(source);
        Objects.requireNonNull(accessPath);
        Objects.requireNonNull(raw);
        children = List.copyOf(children);
    }
}
