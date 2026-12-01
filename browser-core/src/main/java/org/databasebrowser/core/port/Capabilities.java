package org.databasebrowser.core.port;

import java.util.Set;
import org.databasebrowser.core.port.schema.ChangeKind;

public record Capabilities(Set<ChangeKind> changes, boolean queryPlan, boolean analyze, boolean atomicSql) {
    public Capabilities {
        changes = Set.copyOf(changes);
    }
}
