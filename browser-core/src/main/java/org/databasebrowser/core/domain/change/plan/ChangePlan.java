package org.databasebrowser.core.domain.change.plan;

import java.util.List;
import java.util.Set;
import org.databasebrowser.core.domain.change.request.ChangeRequest;
import org.databasebrowser.core.domain.error.Problem;
import org.databasebrowser.core.domain.id.ChangePlanId;
import org.databasebrowser.core.domain.id.ObjectId;
import org.databasebrowser.core.domain.id.SessionId;
import org.databasebrowser.core.domain.schema.Dependencies;

public record ChangePlan(ChangePlanId id, SessionId session, ChangeRequest request, String schemaToken,
    List<ChangeStep> steps, List<DataCheck> checks, Set<ObjectId> affected, Dependencies dependencies,
    List<Problem> problems, List<String> dataLoss, Rollback rollback, boolean applicable) {
    public ChangePlan {
        steps = List.copyOf(steps);
        checks = List.copyOf(checks);
        affected = Set.copyOf(affected);
        problems = List.copyOf(problems);
        dataLoss = List.copyOf(dataLoss);
    }
}
