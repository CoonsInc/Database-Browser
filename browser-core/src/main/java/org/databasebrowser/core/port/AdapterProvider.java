package org.databasebrowser.core.port;

public interface AdapterProvider extends AutoCloseable {
    SchemaReader schema();

    SqlExecutor sql();

    @Override
    void close();
}
