package org.databasebrowser.core.domain.change.request;

import org.databasebrowser.core.domain.id.ObjectId;
import org.databasebrowser.core.domain.schema.constraint.Constraint;

public record AddConstraint(ObjectId table, Constraint constraint) implements ChangeRequest {
    public ChangeKind kind() {
        return ChangeKind.ADD_CONSTRAINT;
    }
}
