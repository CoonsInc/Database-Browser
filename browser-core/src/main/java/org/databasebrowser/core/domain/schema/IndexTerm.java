package org.databasebrowser.core.domain.schema;

import java.util.Optional;

/** Элемент индекса по колонке или выражению. */
public record IndexTerm(Optional<String> column, Optional<String> expression,
    Direction direction, Optional<String> collation) {}
