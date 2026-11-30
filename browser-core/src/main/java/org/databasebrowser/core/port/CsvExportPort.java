package org.databasebrowser.core.port;

import org.databasebrowser.core.domain.export.Cancellation;
import org.databasebrowser.core.domain.export.CsvOptions;
import org.databasebrowser.core.domain.export.CsvResult;
import org.databasebrowser.core.domain.export.RowSource;
import org.databasebrowser.core.domain.export.Target;

/**
 * Пишет порциями без буферизации всех строк и проверяет отмену.
 * Ошибки имеют код IO или CANCELLED. Источник закрывает вызывающая сторона.
 */
public interface CsvExportPort {
    CsvResult exportCsv(
        RowSource rowSource, Target target, CsvOptions options, Cancellation cancellation);
}
