package org.databasebrowser.core.domain.plan;

import java.util.List;
import java.util.Map;

public record QueryPlan(ExplainMode mode, List<PlanNode> roots, String rawOutput, String rawFormat,
    Map<String, String> attributes) {
    public QueryPlan {
        roots = List.copyOf(roots);
        attributes = Map.copyOf(attributes);
    }
}
