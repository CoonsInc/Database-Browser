package org.databasebrowser.core.port;

import java.time.Duration;
import java.util.function.LongSupplier;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.jspecify.annotations.Nullable;

public interface SqlExecutor {
    SqlCursor query(String sql, Duration timeout,
        @Nullable Object... parameters);

    /** Проверяет единственный SELECT и убирает внешние разделители по правилам диалекта. */
    default String singleSelect(String sql) {
        throw new UnsupportedFeatureException("Подсчёт строк не поддерживается");
    }

    /**
     * Подготовка под блокировкой сессии. Возвращённая операция выполняется вне неё,
     * на независимом подключении, и не должна обращаться к активному курсору.
     */
    default LongSupplier prepareReadOnlyScalar(String sql, Duration timeout) {
        throw new UnsupportedFeatureException("Фоновый запрос не поддерживается");
    }
}
