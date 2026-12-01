package org.databasebrowser.core.application.sql;

import java.time.Duration;

public record SqlOptions(int initialBatchSize, Duration timeout, boolean atomic) {
    public static SqlOptions defaults(int batchSize) {
        return new SqlOptions(batchSize, Duration.ofSeconds(30), false);
    }
}
