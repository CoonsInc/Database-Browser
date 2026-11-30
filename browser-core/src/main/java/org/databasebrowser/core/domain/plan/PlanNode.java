package org.databasebrowser.core.domain.plan;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.databasebrowser.core.domain.schema.QualifiedName;

public record PlanNode(String id, NodeType type, String originalType, Optional<QualifiedName> table,
        Optional<QualifiedName> index, Optional<String> condition, String description,
        Metrics metrics, Map<String, String> attributes, List<PlanNode> children) {
    public PlanNode {
        attributes = Map.copyOf(attributes);
        children = List.copyOf(children);
    }
}
