package org.databasebrowser.core.port;

import org.databasebrowser.core.domain.Database;

public interface SchemaReader {
    Database read();
}
