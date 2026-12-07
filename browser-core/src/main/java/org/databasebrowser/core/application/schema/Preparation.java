package org.databasebrowser.core.application.schema;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.databasebrowser.core.domain.SchemaChangeDraft;

public record Preparation(Optional<UUID> planId, SchemaChangeDraft preview, List<FormProblem> problems) {
    public Preparation {
        problems = List.copyOf(problems);
    }
}
