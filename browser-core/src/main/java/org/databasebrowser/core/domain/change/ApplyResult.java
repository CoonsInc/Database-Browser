package org.databasebrowser.core.domain.change;

import java.util.List;
import java.util.Optional;
import org.databasebrowser.core.domain.error.Problem;

public record ApplyResult(
    ApplyStatus status, List<Problem> problems, Optional<String> resultingSchemaToken) {
    public ApplyResult {
        problems = List.copyOf(problems);
    }
}
