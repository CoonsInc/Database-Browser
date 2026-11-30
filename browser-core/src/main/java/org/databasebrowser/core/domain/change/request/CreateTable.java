package org.databasebrowser.core.domain.change.request;

import org.databasebrowser.core.domain.schema.Table;

public record CreateTable(Table table) implements ChangeRequest {
    public ChangeKind kind() {
        return ChangeKind.CREATE_TABLE;
    }
}
