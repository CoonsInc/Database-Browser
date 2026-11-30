package org.databasebrowser.core.domain.export;

import java.util.List;
import org.databasebrowser.core.domain.sql.result.ResultColumn;
import org.databasebrowser.core.domain.sql.result.RowBatch;

/**
 * CsvService закрывает источник даже при ошибке проверки. Размер порции ограничен batchSize.
 * FULL_SOURCE содержит полный результат, REMAINING — остаток прочитанного курсора.
 * Файловый адаптер проверяет отмену и сохраняет типы по правилам форматирования.
 */
public interface RowSource extends AutoCloseable {
    List<ResultColumn> columns();

    RowScope scope();

    RowBatch fetch(int batchSize);

    @Override void close();
}
