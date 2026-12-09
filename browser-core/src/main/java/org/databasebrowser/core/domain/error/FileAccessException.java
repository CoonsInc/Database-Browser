package org.databasebrowser.core.domain.error;

import org.jspecify.annotations.Nullable;

public final class FileAccessException extends CoreException {
    public FileAccessException(String message) {
        super(message);
    }

    public FileAccessException(String message, @Nullable Integer vendorCode, @Nullable String sqlState) {
        super(message, vendorCode, sqlState);
    }
}
