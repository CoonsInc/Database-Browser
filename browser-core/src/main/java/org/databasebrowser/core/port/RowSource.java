package org.databasebrowser.core.port;

import java.util.List;
import java.util.function.BooleanSupplier;
import org.databasebrowser.core.domain.sql.SqlBatch;

public interface RowSource extends AutoCloseable {
    RowScope scope();

    List<String> columns();

    SqlBatch fetch(int size, BooleanSupplier cancelled);

    @Override
    void close();
}
