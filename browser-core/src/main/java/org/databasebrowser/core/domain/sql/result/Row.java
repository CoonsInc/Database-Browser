package org.databasebrowser.core.domain.sql.result;

import java.util.List;
import org.databasebrowser.core.domain.sql.value.SqlValue;

public record Row(List<SqlValue> values) {
    public Row {
        values = List.copyOf(values);
    }
}
