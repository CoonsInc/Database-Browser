package org.databasebrowser.core.port;

import org.databasebrowser.core.domain.id.SessionId;
import org.databasebrowser.core.domain.plan.ExplainMode;
import org.databasebrowser.core.domain.plan.QueryPlan;
import org.databasebrowser.core.domain.sql.SqlRequest;

public interface QueryPlanPort {
    QueryPlan explain(SessionId sessionId, SqlRequest request, ExplainMode mode);
}
