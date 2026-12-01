package org.databasebrowser.core.application.sql;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import org.databasebrowser.core.domain.sql.SqlBatch;

public record SqlResult(Optional<UUID> resultId, List<String> columns, SqlBatch firstBatch, OptionalLong rowsAffected, Duration elapsed) {
    public SqlResult {
        columns = List.copyOf(columns);
    }
}
