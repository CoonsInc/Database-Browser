package org.databasebrowser.core.port;

import java.util.Set;
import org.databasebrowser.core.domain.connections.Capabilities;
import org.databasebrowser.core.domain.connections.DatabaseInfo;

public interface AdapterProvider extends AutoCloseable {
    default boolean checkConnection() {
        return true;
    }

    DatabaseInfo databaseInfo();

    default Capabilities capabilities() {
        return new Capabilities(Set.of(), true, false, false);
    }

    SchemaReader schema();

    SqlExecutor sql();

    Vocabulary vocabluary();

    SchemaChange schemaChange();

    DdlExporter ddlExporter();

    QueryPlanReader queryPlans();

    @Override
    void close();
}
