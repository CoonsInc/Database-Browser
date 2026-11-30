package org.databasebrowser.core.domain.error;

import java.util.Optional;

/** Адаптер удаляет из диагностики данные доступа и секреты. */
public record Diagnostic(Optional<String> vendorCode, Optional<String> sqlState, String safeMessage) {}
