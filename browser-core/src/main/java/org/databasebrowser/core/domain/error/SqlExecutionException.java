package org.databasebrowser.core.domain.error;

import org.jspecify.annotations.Nullable;

public final class SqlExecutionException extends CoreException {
    public SqlExecutionException(String message) {
        super(message);
    }

    public SqlExecutionException(String message, @Nullable Integer vendorCode, @Nullable String sqlState) {
        super(message, vendorCode, sqlState);
    }
}
