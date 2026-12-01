package org.databasebrowser.core.port;

public interface Connection extends AutoCloseable {
    @Override
    void close();
}
