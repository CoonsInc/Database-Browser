package org.databasebrowser.core.port;

import org.databasebrowser.core.domain.change.ApplyResult;
import org.databasebrowser.core.domain.change.plan.PreparedChange;
import org.databasebrowser.core.domain.change.request.ChangeRequest;
import org.databasebrowser.core.domain.id.SessionId;

/** Готовит и применяет изменения схемы. Рецепты не хранят открытые ресурсы. */
public interface SchemaChangePort {
    /**
     * Проверяет черновик, включая колонки без типа. БД доступна только для чтения.
     * Взятые при подготовке блокировки снимаются до возврата.
     */
    PreparedChange prepareChange(SessionId sessionId, ChangeRequest request);

    /**
     * Повторно проверяет схему и данные с защитой от конкурентных изменений.
     * Применяет подтверждённый рецепт. Для устаревшего плана возвращает CONFLICT.
     * При неизвестном исходе сообщает об этом без повтора.
     */
    ApplyResult applyChange(SessionId sessionId, PreparedChange plan);
}
