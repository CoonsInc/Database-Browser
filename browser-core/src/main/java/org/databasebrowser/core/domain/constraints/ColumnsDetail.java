package org.databasebrowser.core.domain.constraints;

import java.util.List;

public interface ColumnsDetail extends ConstraintDetail {
    List<String> columns();
}
