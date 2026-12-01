package org.databasebrowser.core.port;

import java.util.Set;

public interface AdapterProvider extends AutoCloseable {
    String description();

    default boolean checkConnection() {
        return true;
    }

    default DatabaseInfo databaseInfo() {
        return new DatabaseInfo(description(), "", false);
    }

    default Capabilities capabilities() {
        return new Capabilities(Set.of(), true, false, false);
    }

    SchemaReader schema();

    SqlExecutor sql();

    SchemaChange schemaChange();

    DdlExporter ddlExporter();

    QueryPlanReader queryPlans();

    @Override
    void close();
}
