package org.databasebrowser.core.application.sql;

import java.util.List;
import java.util.UUID;
import org.databasebrowser.core.domain.sql.SqlCursor;

final class SqlResultState {
    final UUID id;
    final SqlCursor cursor;
    final SqlOperation operation;
    List<String> columns;
    boolean transferred;
    boolean closing;

    SqlResultState(UUID id, SqlCursor cursor, SqlOperation operation) {
        this.id = id;
        this.cursor = cursor;
        this.operation = operation;
    }
}
