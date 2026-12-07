package org.databasebrowser.core.port;

import java.util.List;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;
import org.jspecify.annotations.Nullable;

public interface SchemaReader {
    Database read();

    default String defaultSchema() {
        return read().schemas().get(0).name();
    }

    /** Возвращает значение для сравнения ревизий схемы и данных. */
    default Object revision() {
        return 0;
    }

    default boolean sameIdentifier(String left, String right) {
        return left.equals(right);
    }

    default boolean editable(SchemaObjectRef object, @Nullable String sourceSql) {
        return sourceSql != null;
    }

    default List<SchemaObjectRef> references(SchemaObjectRef object, String sourceSql,
        List<SchemaObjectRef> candidates) {
        return List.of();
    }
}
