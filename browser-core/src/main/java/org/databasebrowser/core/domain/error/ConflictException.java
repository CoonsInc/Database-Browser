package org.databasebrowser.core.domain.error;

import org.jspecify.annotations.Nullable;

public final class ConflictException extends CoreException {
    public ConflictException(String message) {
        super(message);
    }

    public ConflictException(String message, @Nullable Integer vendorCode, @Nullable String sqlState) {
        super(message, vendorCode, sqlState);
    }
}
