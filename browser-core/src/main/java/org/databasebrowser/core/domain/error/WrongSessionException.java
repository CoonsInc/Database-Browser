package org.databasebrowser.core.domain.error;

public final class WrongSessionException extends CoreException {
    public WrongSessionException(String message) {
        super(message);
    }
}
