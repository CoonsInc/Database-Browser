package org.databasebrowser.core.port;

import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.core.domain.sql.SqlBatch;

/** Хранилище вытесненных страниц одного результата. */
public interface ResultStorage extends AutoCloseable {
    static ResultStorage unavailable() {
        throw new UnsupportedFeatureException("Хранилище для вытесненных страниц не настроено");
    }

    void write(int index, SqlBatch page);
    SqlBatch read(int index);
    boolean contains(int index);
    @Override
    void close();
}
