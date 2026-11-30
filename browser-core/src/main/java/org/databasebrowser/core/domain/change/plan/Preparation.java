package org.databasebrowser.core.domain.change.plan;

import java.util.List;
import java.util.Optional;
import org.databasebrowser.core.domain.error.Problem;

public record Preparation(Optional<ChangePlan> plan, List<Problem> problems) {
    public Preparation {
        problems = List.copyOf(problems);
    }
}
