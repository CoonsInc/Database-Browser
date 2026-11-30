package org.databasebrowser.core.domain.sql.result;

import java.util.List;
import java.util.Optional;
import org.databasebrowser.core.domain.error.Problem;
import org.databasebrowser.core.domain.id.ResultId;

public record SqlExecution(SqlStatus status, Optional<ResultId> result, List<ResultColumn> columns,
    RowBatch firstBatch, Statistics statistics, List<Problem> warnings) {
    public SqlExecution {
        columns = List.copyOf(columns);
        warnings = List.copyOf(warnings);
    }
}
