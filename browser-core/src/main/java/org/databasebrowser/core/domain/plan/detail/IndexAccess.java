package org.databasebrowser.core.domain.plan.detail;

import java.util.Objects;

public record IndexAccess(String name, boolean covering) implements AccessPath {
    public IndexAccess {
        Objects.requireNonNull(name);
    }

    @Override
    public String displayName() {
        return (covering ? "Covering index " : "Index ") + name;
    }
}
