package org.databasebrowser.core.port;

import java.util.List;
import org.databasebrowser.core.domain.sql.PlanNode;

public interface QueryPlanReader {
    List<PlanNode> explain(String sql, Object... parameters);
}
