package org.databasebrowser.core.domain.change.request;

import org.databasebrowser.core.domain.id.ObjectId;
import org.databasebrowser.core.domain.schema.View;

public record AlterView(ObjectId original, View desired) implements ChangeRequest {
    public ChangeKind kind() {
        return ChangeKind.ALTER_VIEW;
    }
}
