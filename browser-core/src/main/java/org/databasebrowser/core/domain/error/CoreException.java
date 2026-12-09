package org.databasebrowser.core.domain.error;

import org.jspecify.annotations.Nullable;

public abstract class CoreException extends RuntimeException {
    private final @Nullable Integer vendorCode;
    private final @Nullable String sqlState;

    protected CoreException(String message) {
        this(message, null, null);
    }

    protected CoreException(String message, @Nullable Integer vendorCode, @Nullable String sqlState) {
        super(message);
        this.vendorCode = vendorCode;
        this.sqlState = sqlState;
    }

    public @Nullable Integer vendorCode() {
        return vendorCode;
    }

    public @Nullable String sqlState() {
        return sqlState;
    }
}
