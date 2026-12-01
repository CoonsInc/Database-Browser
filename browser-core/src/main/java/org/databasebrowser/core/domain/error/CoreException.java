package org.databasebrowser.core.domain.error;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

public final class CoreException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final ErrorCode code;
    private final @Nullable Integer vendorCode;
    private final @Nullable String sqlState;

    public CoreException(ErrorCode code, String message) {
        this(code, message, null, null);
    }

    public CoreException(ErrorCode code, String message, @Nullable Integer vendorCode, @Nullable String sqlState) {
        super(message);
        this.code = Objects.requireNonNull(code);
        this.vendorCode = vendorCode;
        this.sqlState = sqlState;
    }

    public ErrorCode code() {
        return code;
    }

    public @Nullable Integer vendorCode() {
        return vendorCode;
    }

    public @Nullable String sqlState() {
        return sqlState;
    }
}
