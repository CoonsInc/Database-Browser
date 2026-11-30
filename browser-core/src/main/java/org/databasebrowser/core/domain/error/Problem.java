package org.databasebrowser.core.domain.error;

import java.util.Map;
import java.util.Objects;

public record Problem(
    String code, Severity severity, String path, String message, Map<String, String> details) {
    public Problem {
        Objects.requireNonNull(code);
        Objects.requireNonNull(severity);
        Objects.requireNonNull(path);
        Objects.requireNonNull(message);
        details = Map.copyOf(details);
    }

    public static Problem error(String code, String path, String message) {
        return new Problem(code, Severity.ERROR, path, message, Map.of());
    }
}
