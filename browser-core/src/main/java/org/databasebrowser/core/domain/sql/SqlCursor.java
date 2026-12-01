package org.databasebrowser.core.domain.sql;

import java.util.List;

public interface SqlCursor extends AutoCloseable {
    List<String> columns();

    SqlBatch fetch(int size);

    @Override
    void close();
}
