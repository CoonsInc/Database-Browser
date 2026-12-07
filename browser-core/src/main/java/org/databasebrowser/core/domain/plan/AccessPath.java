package org.databasebrowser.core.domain.plan;

import java.util.Objects;

public sealed interface AccessPath
    permits AccessPath.Direct, AccessPath.Index, AccessPath.AutomaticIndex, AccessPath.PrimaryKey {
    record Direct() implements AccessPath {}

    record Index(String name, boolean covering) implements AccessPath {
        public Index {
            Objects.requireNonNull(name);
        }
    }

    record AutomaticIndex(boolean covering) implements AccessPath {}

    record PrimaryKey() implements AccessPath {}
}
