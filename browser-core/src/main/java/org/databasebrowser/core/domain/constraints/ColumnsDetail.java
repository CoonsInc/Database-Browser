package org.databasebrowser.core.domain.constraints;

import java.util.List;

public record ColumnsDetail(List<String> columns) implements ConstraintDetail {
    public ColumnsDetail {
        columns = List.copyOf(columns);
    }
}
