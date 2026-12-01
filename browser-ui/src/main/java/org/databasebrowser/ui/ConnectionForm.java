package org.databasebrowser.ui;

import java.util.List;
import org.databasebrowser.core.domain.connections.ConnectionValue;

record ConnectionForm(String adapter, String name, List<ConnectionValue> values) {}
