package org.databasebrowser.core.domain;

public record Index(String name, String terms, boolean unique, String predicate) {
    public Index {
        if (name == null || name.isBlank() || terms == null || terms.isBlank())
            throw new IllegalArgumentException("index");
    }
}
