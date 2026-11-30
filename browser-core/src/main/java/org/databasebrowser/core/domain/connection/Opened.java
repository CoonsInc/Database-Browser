package org.databasebrowser.core.domain.connection;

import org.databasebrowser.core.domain.id.SessionId;

public record Opened(SessionId id, DatabaseInfo info) {}
