package org.databasebrowser.core.domain.change.request;

import org.databasebrowser.core.domain.id.ObjectId;
import org.databasebrowser.core.domain.schema.Column;

public record AddColumn(ObjectId table, Column column) implements ChangeRequest {
    public ChangeKind kind() {
        return ChangeKind.ADD_COLUMN;
    }
}
