package org.databasebrowser.core.domain.export;

/** Адрес назначения, который интерпретирует файловый адаптер. */
public record Target(String value) {
    public Target {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("target");
        }
    }
}
