package org.databasebrowser.core.domain.error;

import org.jspecify.annotations.Nullable;

public final class ConnectionException extends CoreException {
    public ConnectionException(String message) {
        super(message);
    }

    public ConnectionException(String message, @Nullable Integer vendorCode, @Nullable String sqlState) {
        super(message, vendorCode, sqlState);
    }
}
