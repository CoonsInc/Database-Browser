package org.databasebrowser.core.domain.change.request;

import org.databasebrowser.core.domain.id.ObjectId;

public record DropTable(ObjectId table) implements ChangeRequest {
    public ChangeKind kind() {
        return ChangeKind.DROP_TABLE;
    }
}
