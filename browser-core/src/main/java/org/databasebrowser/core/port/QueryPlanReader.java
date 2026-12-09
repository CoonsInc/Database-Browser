package org.databasebrowser.core.port;

import java.time.Duration;
import java.util.List;
import org.databasebrowser.core.domain.plan.PlanNode;
import org.jspecify.annotations.Nullable;

public interface QueryPlanReader {
    List<PlanNode> explain(String sql, Duration timeout, boolean analyze,
        @Nullable Object... parameters);
}
