package org.databasebrowser.core.port;

import java.util.List;
import org.databasebrowser.core.domain.connection.Capabilities;
import org.databasebrowser.core.domain.connection.DatabaseInfo;
import org.databasebrowser.core.domain.connection.SupportedType;
import org.databasebrowser.core.domain.id.SessionId;

public interface DatabaseInfoPort {
    DatabaseInfo getDatabaseInfo(SessionId sessionId);

    Capabilities getCapabilities(SessionId sessionId);

    List<SupportedType> getSupportedTypes(SessionId sessionId);
}
