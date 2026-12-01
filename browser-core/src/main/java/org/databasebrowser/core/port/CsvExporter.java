package org.databasebrowser.core.port;

import java.nio.file.Path;
import org.databasebrowser.core.domain.sql.SqlCursor;

public interface CsvExporter {
    void export(SqlCursor cursor, Path target);
}
