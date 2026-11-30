package org.databasebrowser.core.port;

import org.databasebrowser.core.domain.id.OperationId;
import org.databasebrowser.core.domain.id.ResultId;
import org.databasebrowser.core.domain.id.SessionId;
import org.databasebrowser.core.domain.sql.CancelResult;
import org.databasebrowser.core.domain.sql.SqlRequest;
import org.databasebrowser.core.domain.sql.result.RowBatch;
import org.databasebrowser.core.domain.sql.result.SqlExecution;

/**
 * SINGLE_STATEMENT отклоняет скрипты целиком средствами движка, без разбиения по точке с запятой.
 * У каждого результата уникальный UUID. Отключение освобождает все ресурсы и активные операции.
 * Адаптер выполняет переданный SQL без переписывания и автоматических повторов.
 */
public interface SqlExecutionPort {
    SqlExecution execute(SessionId sessionId, SqlRequest request);

    RowBatch fetchRows(SessionId sessionId, ResultId resultId, int batchSize);

    /**
     * Читает порцию под отдельным идентификатором. Для отменяемого чтения адаптер
     * переопределяет этот метод и регистрирует идентификатор для cancel.
     */
    default RowBatch fetchRows(
        SessionId sessionId, ResultId resultId, OperationId operationId, int batchSize) {
        return fetchRows(sessionId, resultId, batchSize);
    }

    /**
     * Отменяет конкретную операцию. Принимает запрос до регистрации в движке
     * и во время execute, explain или fetchRows, без ожидания завершения.
     */
    CancelResult cancel(SessionId sessionId, OperationId operationId);

    /** Освобождает курсор. Вызов можно повторить после сбоя или частичной очистки. */
    void closeResult(SessionId sessionId, ResultId resultId);
}
