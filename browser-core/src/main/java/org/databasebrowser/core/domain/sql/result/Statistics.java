package org.databasebrowser.core.domain.sql.result;

import java.time.Duration;
import java.util.OptionalLong;

public record Statistics(
    Duration elapsed, long receivedRows, OptionalLong affectedRows, OptionalLong totalRows) {}
