package org.databasebrowser.core.domain.sql;

import java.time.Duration;
import java.util.List;

public interface SqlCursor extends AutoCloseable {
    List<String> columns();

    SqlBatch fetch(int size);

    long rowsFetched();

    long rowsAffected();

    Duration elapsed();

    void cancel();

    @Override
    void close();
}
