package org.databasebrowser.ui.connection;

import java.util.List;
import org.databasebrowser.core.domain.connections.ConnectionValue;

public record ConnectionForm(String adapter, String name, List<ConnectionValue> values) {}
