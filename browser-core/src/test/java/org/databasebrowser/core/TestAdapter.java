package org.databasebrowser.core;

import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.databasebrowser.core.application.services.ConnectionService;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.connections.ConnectionParam;
import org.databasebrowser.core.domain.connections.ConnectionValue;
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

    static ConnectionService browser(Function<List<ConnectionValue>, AdapterProvider> open) {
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
        return new ConnectionService(Map.of("test", factory), (path, text) -> {});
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
    public Vocabulary vocabulary() {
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
