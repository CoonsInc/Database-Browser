package org.databasebrowser.core.domain.connection;

import java.util.Map;
import org.databasebrowser.core.domain.id.AdapterId;

public record DatabaseInfo(
    AdapterId dialect, String product, String version, Map<String, String> attributes) {
    public DatabaseInfo {
        attributes = Map.copyOf(attributes);
    }
}
