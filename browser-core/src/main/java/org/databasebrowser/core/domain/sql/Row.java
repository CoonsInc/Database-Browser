package org.databasebrowser.core.domain.sql;

import java.util.List;

public record Row(List<Object> values) {
    public Row {
        values = List.copyOf(values);
    }
}
