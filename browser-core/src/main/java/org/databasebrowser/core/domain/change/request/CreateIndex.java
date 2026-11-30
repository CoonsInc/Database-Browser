package org.databasebrowser.core.domain.change.request;

import org.databasebrowser.core.domain.schema.Index;

public record CreateIndex(Index index) implements ChangeRequest {
    public ChangeKind kind() {
        return ChangeKind.CREATE_INDEX;
    }
}
