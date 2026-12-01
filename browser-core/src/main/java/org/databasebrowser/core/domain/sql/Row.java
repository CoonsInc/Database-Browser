package org.databasebrowser.core.domain.sql;

import java.util.List;
import org.jspecify.annotations.Nullable;

public record Row(List<@Nullable Object> values) {
    public Row {
        values = copyValues(values);
    }

    @Override
    public List<@Nullable Object> values() {
        return copyValues(values);
    }

    public @Nullable Object valueAt(int index) {
        return copyValue(values.get(index));
    }

    private static List<@Nullable Object> copyValues(List<@Nullable Object> values) {
        return values.stream().map(Row::copyValue).toList();
    }

    private static @Nullable Object copyValue(@Nullable Object value) {
        return value instanceof byte[] bytes ? bytes.clone() : value;
    }
}
