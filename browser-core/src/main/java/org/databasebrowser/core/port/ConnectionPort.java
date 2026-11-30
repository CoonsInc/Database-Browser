package org.databasebrowser.core.port;

import org.databasebrowser.core.domain.connection.ConnectionOptions;
import org.databasebrowser.core.domain.connection.Opened;
import org.databasebrowser.core.domain.id.SessionId;

/**
 * Каждая сессия получает уникальный UUID. Повторное отключение безопасно.
 * Отключение совместимо с отменой и освобождает результаты и активные операции.
 * Ошибки содержат безопасную диагностику.
 */
public interface ConnectionPort<T extends ConnectionOptions> {
    /** Открывает сессию с настройками этого адаптера. */
    Opened connect(T options);

    boolean checkConnection(SessionId sessionId);

    void disconnect(SessionId sessionId);
}
