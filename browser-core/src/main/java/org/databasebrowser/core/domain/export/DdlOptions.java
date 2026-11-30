package org.databasebrowser.core.domain.export;

import java.util.Set;
import org.databasebrowser.core.domain.id.ObjectId;

public record DdlOptions(boolean wholeSchema, Set<ObjectId> selected, DependencyPolicy dependencies) {
    public DdlOptions {
        selected = Set.copyOf(selected);
    }
}
