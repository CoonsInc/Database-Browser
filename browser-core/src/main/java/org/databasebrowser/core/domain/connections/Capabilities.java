package org.databasebrowser.core.domain.connections;

import java.util.Set;
import org.databasebrowser.core.domain.schema.change.ChangeKind;

public record Capabilities(Set<ChangeKind> changes, boolean queryPlan, boolean analyze, boolean atomicSql) {
    public Capabilities {
        changes = Set.copyOf(changes);
    }
}
