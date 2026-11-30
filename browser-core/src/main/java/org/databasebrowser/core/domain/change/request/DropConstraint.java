package org.databasebrowser.core.domain.change.request;

import org.databasebrowser.core.domain.id.ObjectId;

public record DropConstraint(ObjectId table, String constraintName) implements ChangeRequest {
    public ChangeKind kind() {
        return ChangeKind.DROP_CONSTRAINT;
    }
}
