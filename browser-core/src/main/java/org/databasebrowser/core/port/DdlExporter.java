package org.databasebrowser.core.port;

import org.databasebrowser.core.domain.Database;

public interface DdlExporter {
    String export(Database database);
}
