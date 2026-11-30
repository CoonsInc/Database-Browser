package org.databasebrowser.core.domain.change.plan;

import java.util.List;

public record ChangeStep(StepKind kind, String description, List<String> previewSql) {
    public ChangeStep {
        previewSql = List.copyOf(previewSql);
    }
}
