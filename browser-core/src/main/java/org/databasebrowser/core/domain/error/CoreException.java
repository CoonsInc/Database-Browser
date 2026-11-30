package org.databasebrowser.core.domain.error;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class CoreException extends RuntimeException {
    private final ErrorCode code;
    private final List<Problem> problems;
    private final Optional<Diagnostic> diagnostic;

    public CoreException(ErrorCode code, String message) {
        this(code, message, List.of(), Optional.empty());
    }

    public CoreException(
        ErrorCode code, String message, List<Problem> problems, Optional<Diagnostic> diagnostic) {
        super(message);
        this.code = Objects.requireNonNull(code);
        this.problems = List.copyOf(problems);
        this.diagnostic = Objects.requireNonNull(diagnostic);
    }

    public ErrorCode code() {
        return code;
    }

    public List<Problem> problems() {
        return problems;
    }

    public Optional<Diagnostic> diagnostic() {
        return diagnostic;
    }
}
