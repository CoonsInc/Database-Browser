package org.databasebrowser.core.domain.id;

public record AdapterId(String value) {
    public AdapterId {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("adapter id");
        }
    }
}
