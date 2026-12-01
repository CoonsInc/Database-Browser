package org.databasebrowser.core.port;

import org.databasebrowser.core.domain.ChangePlan;
import org.databasebrowser.core.domain.Database;

public interface SchemaChange {
    ChangePlan plan(Database current, Database target);

    void apply(ChangePlan plan);
}
