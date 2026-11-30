package org.databasebrowser.core.domain.connection;

import java.util.Map;
import java.util.Set;
import org.databasebrowser.core.domain.change.request.ChangeKind;
import org.databasebrowser.core.domain.sql.ExecutionMode;
import org.databasebrowser.core.domain.sql.TransactionPolicy;

public record Capabilities(Map<ChangeKind, Support> changes, boolean queryPlan, boolean analyze,
    Set<ExecutionMode> executionModes, Set<TransactionPolicy> transactions) {
    public Capabilities {
        changes = Map.copyOf(changes);
        executionModes = Set.copyOf(executionModes);
        transactions = Set.copyOf(transactions);
    }

    public Support support(ChangeKind kind) {
        return changes.getOrDefault(kind, Support.UNSUPPORTED);
    }
}
