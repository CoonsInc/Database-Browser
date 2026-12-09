package org.databasebrowser.core.domain.error;

import org.jspecify.annotations.Nullable;

public final class BusyTimeoutException extends CoreException {
    public BusyTimeoutException(String message, @Nullable Integer vendorCode, @Nullable String sqlState) {
        super(message, vendorCode, sqlState);
    }
}
