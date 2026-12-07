package org.databasebrowser.core.domain.error;

public final class SessionClosedException extends CoreException {
    public SessionClosedException(String message) {
        super(message);
    }
}
