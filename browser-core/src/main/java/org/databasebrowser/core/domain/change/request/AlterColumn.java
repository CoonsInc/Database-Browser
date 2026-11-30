package org.databasebrowser.core.domain.change.request;

import org.databasebrowser.core.domain.id.ObjectId;
import org.databasebrowser.core.domain.schema.Column;

public record AlterColumn(ObjectId table, String originalName, Column desired)
    implements ChangeRequest {
    public ChangeKind kind() {
        return ChangeKind.ALTER_COLUMN;
    }
}
