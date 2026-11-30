package org.databasebrowser.core.domain.sql;

import java.time.Duration;

public record SqlOptions(ExecutionMode mode, TransactionPolicy transaction, int initialBatchSize,
    Duration timeout) {}
