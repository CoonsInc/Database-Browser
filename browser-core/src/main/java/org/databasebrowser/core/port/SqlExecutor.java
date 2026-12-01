package org.databasebrowser.core.port;

import org.databasebrowser.core.domain.sql.SqlCursor;

public interface SqlExecutor {
    SqlCursor query(String sql, Object... parameters);
}
