package org.databasebrowser.core.domain;

import java.util.List;

public record ChangePlan(List<DdlOperation> operations) {
    public ChangePlan {
        operations = List.copyOf(operations);
    }

    public boolean blocked() {
        return operations.stream().anyMatch(operation -> !operation.errors().isEmpty());
    }
}
