package org.databasebrowser.sqlite;

import java.nio.file.Path;
import org.databasebrowser.core.domain.connection.ConnectionOptions;

/** Путь к SQLite, режим доступа и ожидание освобождения блокировки. */
public record SqliteOptions(String location, boolean readOnly, int busyTimeoutMs)
    implements ConnectionOptions {
    static final String IN_MEMORY = ":memory:";
    private static final int DEFAULT_BUSY_TIMEOUT_MS = 3000;

    /** Создаёт настройки файла с доступом на запись и обычным таймаутом. */
    public static SqliteOptions file(Path path) {
        return new SqliteOptions(path.toAbsolutePath().toString(), false, DEFAULT_BUSY_TIMEOUT_MS);
    }

    /** Создаёт настройки временной базы в памяти. */
    public static SqliteOptions inMemory() {
        return new SqliteOptions(IN_MEMORY, false, DEFAULT_BUSY_TIMEOUT_MS);
    }

    @Override
    public String toString() {
        return "SqliteOptions[location=<redacted>, readOnly=" + readOnly
            + ", busyTimeoutMs=" + busyTimeoutMs + "]";
    }
}
