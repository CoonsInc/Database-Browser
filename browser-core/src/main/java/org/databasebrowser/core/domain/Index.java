package org.databasebrowser.core.domain;

import org.jspecify.annotations.Nullable;

public record Index(String name, String terms, boolean unique, @Nullable String predicate) {
    public Index {
        if (name == null || name.isBlank() || terms == null || terms.isBlank())
            throw new IllegalArgumentException("index");
    }
}
