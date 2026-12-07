package org.databasebrowser.core;

import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.databasebrowser.core.application.session.BrowserSessions;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.connections.ConnectionParam;
import org.databasebrowser.core.domain.connections.ConnectionValue;
import org.databasebrowser.core.domain.connections.DatabaseInfo;
import org.databasebrowser.core.port.AdapterFactory;
import org.databasebrowser.core.port.AdapterProvider;
import org.databasebrowser.core.port.DdlExporter;
import org.databasebrowser.core.port.QueryPlanReader;
import org.databasebrowser.core.port.SchemaChange;
import org.databasebrowser.core.port.SchemaReader;
import org.databasebrowser.core.port.SqlExecutor;
import org.databasebrowser.core.port.Vocabulary;

class TestAdapter implements AdapterProvider {
    static final BooleanSupplier RUN = () -> false;
    SqlExecutor executor;
    Runnable disconnect = () -> {};

    static BrowserSessions browser(Function<List<ConnectionValue>, AdapterProvider> open) {
        var factory = new AdapterFactory() {
            @Override
            public List<ConnectionParam> availableParams() {
                return List.of();
            }

            @Override
            public AdapterProvider connect(List<ConnectionValue> values) {
                return open.apply(values);
            }
        };
        return new BrowserSessions(Map.of("test", factory), (path, text) -> {});
    }

    @Override
    public DatabaseInfo databaseInfo() {
        return new DatabaseInfo("Test database", "", false);
    }

    @Override
    public SchemaReader schema() {
        return () -> new Database(List.of());
    }

    @Override
    public SqlExecutor sql() {
        return executor;
    }

    @Override
    public Vocabulary vocabluary() {
        throw new UnsupportedOperationException();
    }

    @Override
    public SchemaChange schemaChange() {
        throw new UnsupportedOperationException();
    }

    @Override
    public DdlExporter ddlExporter() {
        return database -> "";
    }

    @Override
    public QueryPlanReader queryPlans() {
        return (sql, timeout, analyze, stop, parameters) -> List.of();
    }

    @Override
    public void close() {
        disconnect.run();
    }
}
