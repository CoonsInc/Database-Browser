package org.databasebrowser.core.domain;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

public record Index(String name, String terms, boolean unique, @Nullable String predicate,
    @Nullable String sourceSql) {
    public Index {
        Objects.requireNonNull(name);
        Objects.requireNonNull(terms);
    }
}
