package org.databasebrowser.core.domain.connection;

import org.databasebrowser.core.domain.id.AdapterId;
import org.databasebrowser.core.domain.id.SessionId;

public record Session(SessionId id, AdapterId adapter, String displayName, DatabaseInfo info) {}
