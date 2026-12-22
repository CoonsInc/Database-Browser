package org.databasebrowser.core.port;

public interface AdapterProvider extends AutoCloseable {
    default boolean checkConnection() {
        return true;
    }

    default boolean readOnly() {
        return false;
    }

    default TransactionManager transactions() {
        return TransactionManager.AUTO_ONLY;
    }

    SchemaReader schema();

    SqlExecutor sql();

    Vocabulary vocabulary();

    SchemaChange schemaChange();

    DdlExporter ddlExporter();

    QueryPlanReader queryPlans();

    @Override
    void close();
}
