package org.databasebrowser.core.domain.change.request;

import org.databasebrowser.core.domain.id.ObjectId;

public record DropView(ObjectId view) implements ChangeRequest {
    public ChangeKind kind() {
        return ChangeKind.DROP_VIEW;
    }
}
