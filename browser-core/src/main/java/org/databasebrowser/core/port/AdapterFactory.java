package org.databasebrowser.core.port;

import java.util.List;
import org.databasebrowser.core.domain.connections.ConnectionParam;
import org.databasebrowser.core.domain.connections.ConnectionValue;

public interface AdapterFactory {
    List<ConnectionParam> availableParams();

    AdapterProvider connect(List<ConnectionValue> values);
}
