package org.databasebrowser.core.port;

import java.nio.file.Path;
import java.util.function.BooleanSupplier;

public interface CsvExportPort {
    long export(Path target, RowSource rows, CsvOptions options, BooleanSupplier cancelled);
}
