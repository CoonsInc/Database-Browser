package org.databasebrowser.core.domain.change.plan;

import java.util.Optional;

public record DataCheck(CheckKind kind, String description, Optional<Boolean> passed) {}
