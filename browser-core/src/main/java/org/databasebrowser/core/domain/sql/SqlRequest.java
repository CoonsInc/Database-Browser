package org.databasebrowser.core.domain.sql;

import java.util.List;
import org.databasebrowser.core.domain.id.OperationId;

/** Идентификатор операции резервируется через newOperationId до запуска SQL или EXPLAIN. */
public record SqlRequest(OperationId operationId, String sql, List<SqlParameter> parameters,
    SqlOptions options) {
    public SqlRequest {
        parameters = List.copyOf(parameters);
    }
}
