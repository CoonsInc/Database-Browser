package org.databasebrowser.core.domain.schema.constraint;

import java.util.Optional;

public record Check(Optional<String> name, String expression) implements Constraint {}
