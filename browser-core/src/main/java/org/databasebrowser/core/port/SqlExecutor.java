package org.databasebrowser.core.port;

import java.time.Duration;
import java.util.function.BooleanSupplier;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.jspecify.annotations.Nullable;

public interface SqlExecutor {
    SqlCursor query(String sql, Duration timeout, boolean atomic, BooleanSupplier cancelled,
        @Nullable Object... parameters);
}
