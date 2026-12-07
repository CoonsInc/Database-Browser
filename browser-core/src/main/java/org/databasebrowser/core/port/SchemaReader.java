package org.databasebrowser.core.port;

import java.util.List;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;

public interface SchemaReader {
    Database read();

    default String defaultSchema() {
        return read().schemas().get(0).name();
    }

    /** Версия структуры для повторного использования снимка схемы. */
    default Object schemaRevision() {
        return revision();
    }

    /** Возвращает значение для сравнения ревизий схемы и данных. */
    default Object revision() {
        return 0;
    }

    default boolean sameIdentifier(String left, String right) {
        return left.equals(right);
    }

    default List<SchemaObjectRef> references(SchemaObjectRef object, String sourceSql,
        List<SchemaObjectRef> candidates) {
        return List.of();
    }
}
