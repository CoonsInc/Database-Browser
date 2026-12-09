package org.databasebrowser.core.domain.sql;

import java.util.List;
import java.util.OptionalLong;

public interface SqlCursor extends AutoCloseable {
    List<String> columns();

    default OptionalLong rowsAffected() {
        return OptionalLong.empty();
    }

    SqlBatch fetch(int size);

    @Override
    void close();
}
