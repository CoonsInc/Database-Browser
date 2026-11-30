package org.databasebrowser.core.domain.sql;

import java.util.Objects;
import java.util.Optional;
import org.databasebrowser.core.domain.sql.value.SqlValue;

public record SqlParameter(int position, Optional<String> declaredType, SqlValue value) {
    public SqlParameter {
        Objects.requireNonNull(value);
    }
}
