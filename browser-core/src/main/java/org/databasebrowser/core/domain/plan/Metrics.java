package org.databasebrowser.core.domain.plan;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;

public record Metrics(Optional<BigDecimal> estimatedRows, Optional<BigDecimal> cost,
    OptionalLong actualRows, OptionalDouble actualMillis) {}
