package org.databasebrowser.core.domain.plan.detail;

public record DirectAccess() implements AccessPath {
    @Override
    public String displayName() {
        return "Direct access";
    }
}
