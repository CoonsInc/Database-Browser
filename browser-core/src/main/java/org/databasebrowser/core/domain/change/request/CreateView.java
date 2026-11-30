package org.databasebrowser.core.domain.change.request;

import org.databasebrowser.core.domain.schema.View;

public record CreateView(View view) implements ChangeRequest {
    public ChangeKind kind() {
        return ChangeKind.CREATE_VIEW;
    }
}
