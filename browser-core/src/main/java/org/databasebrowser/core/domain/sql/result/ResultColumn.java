package org.databasebrowser.core.domain.sql.result;

import java.util.Optional;

public record ResultColumn(String label, Optional<String> declaredType, Optional<Boolean> nullable) {}
