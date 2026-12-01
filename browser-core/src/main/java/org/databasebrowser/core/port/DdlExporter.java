package org.databasebrowser.core.port;

import java.util.List;
import org.databasebrowser.core.domain.Database;

public interface DdlExporter {
    String export(Database database);

    default List<String> warnings(Database database) {
        return List.of();
    }
}
