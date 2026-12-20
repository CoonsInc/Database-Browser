package org.databasebrowser.sqlite.domain.plan;

import org.databasebrowser.core.domain.plan.detail.AccessPath;

public record SqliteAutomaticIndexAccess(boolean covering) implements AccessPath {

    @Override
    public String displayName() {
        return covering ? "автоматический покрывающий индекс" : "автоматический индекс";
    }
}
