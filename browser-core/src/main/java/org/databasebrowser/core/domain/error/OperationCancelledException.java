package org.databasebrowser.core.domain.error;

import org.jspecify.annotations.Nullable;

public final class OperationCancelledException extends CoreException {
    public OperationCancelledException(String message) {
        super(message);
    }

    public OperationCancelledException(String message, @Nullable Integer vendorCode, @Nullable String sqlState) {
        super(message, vendorCode, sqlState);
    }
}
