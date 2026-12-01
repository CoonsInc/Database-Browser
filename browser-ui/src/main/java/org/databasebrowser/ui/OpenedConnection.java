package org.databasebrowser.ui;

import org.databasebrowser.core.application.session.SessionUseCases;
import org.databasebrowser.core.domain.Database;

record OpenedConnection(SessionUseCases connection, Database snapshot, boolean canCreateTable, String description) {}
