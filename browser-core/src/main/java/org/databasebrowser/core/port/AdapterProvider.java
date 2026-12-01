package org.databasebrowser.core.port;

public interface AdapterProvider extends AutoCloseable {
    SchemaReader schema();

    SqlExecutor sql();

    SchemaChange schemaChange();

    DdlExporter ddlExporter();

    QueryPlanReader queryPlans();

    @Override
    void close();
}
