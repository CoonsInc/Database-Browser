package org.databasebrowser.ui.connection;

import org.databasebrowser.core.application.DatabaseServices;
import org.databasebrowser.core.domain.Database;

public record OpenedConnection(DatabaseServices connection, Database snapshot, boolean canCreateTable) {}
