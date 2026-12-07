package org.databasebrowser.core.domain.connections;

public record DatabaseInfo(String product, String version, boolean readOnly) {}
