package org.databasebrowser.core.domain.error;

public final class Errors {
    private Errors() {}

    public static CoreException error(ErrorCode code, String message) {
        return new CoreException(code, message);
    }
}
