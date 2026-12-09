package org.databasebrowser.core.domain.plan;

import java.util.List;

public sealed interface PlanNode permits ScanNode, SearchNode, SortNode, GroupNode, UnknownNode {
    String raw();

    List<PlanNode> children();
}
