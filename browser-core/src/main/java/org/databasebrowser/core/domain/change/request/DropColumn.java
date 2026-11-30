package org.databasebrowser.core.domain.change.request;

import org.databasebrowser.core.domain.id.ObjectId;

public record DropColumn(ObjectId table, String column) implements ChangeRequest {
    public ChangeKind kind() {
        return ChangeKind.DROP_COLUMN;
    }
}
