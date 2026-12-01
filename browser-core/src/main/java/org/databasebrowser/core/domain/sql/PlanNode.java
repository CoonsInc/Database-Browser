package org.databasebrowser.core.domain.sql;

import java.util.List;
import org.jspecify.annotations.Nullable;

public record PlanNode(PlanNodeType type, @Nullable String table, @Nullable String index,
    @Nullable String condition, @Nullable String note, String raw, List<PlanNode> children) {
    public PlanNode {
        if (type == null || raw == null) {
            throw new IllegalArgumentException("plan node");
        }
        children = List.copyOf(children);
    }
}
