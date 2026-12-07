package org.databasebrowser.core.domain.plan.detail;

public record PrimaryKeyAccess() implements AccessPath {
    @Override
    public String displayName() {
        return "Primary key";
    }
}
