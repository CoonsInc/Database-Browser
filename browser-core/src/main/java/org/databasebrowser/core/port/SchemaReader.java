package org.databasebrowser.core.port;

import org.databasebrowser.core.domain.Database;

public interface SchemaReader {
    Database read();

    default String defaultSchema() {
        return read().schemas().get(0).name();
    }

    /** Версия структуры для повторного использования снимка схемы. */
    Object getSchemaVersion();

    /** Версия структуры и данных для проверки актуальности черновика изменения. */
    Object getDatabaseVersion();

    default boolean sameIdentifier(String left, String right) {
        return left.equals(right);
    }
}
