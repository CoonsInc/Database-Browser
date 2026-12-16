package org.databasebrowser.core.port;

import java.nio.file.Path;
import java.util.function.BooleanSupplier;
import org.databasebrowser.core.domain.export.CsvOptions;
import org.databasebrowser.core.domain.sql.SqlCursor;

public interface CsvExportPort {
    /** Записывает строки из курсора, которым управляет вызывающая сторона. */
    long export(Path target, SqlCursor rows, CsvOptions options);

    /** При поддержке отмены между порциями проверяет флаг также перед публикацией файла. */
    default long export(Path target, SqlCursor rows, CsvOptions options, BooleanSupplier cancelled) {
        return export(target, rows, options);
    }
}
