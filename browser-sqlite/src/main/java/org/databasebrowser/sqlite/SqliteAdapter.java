package org.databasebrowser.sqlite;

import java.sql.SQLException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.core.port.AdapterProvider;
import org.databasebrowser.core.port.DdlExporter;
import org.databasebrowser.core.port.QueryPlanReader;
import org.databasebrowser.core.port.SchemaChange;
import org.databasebrowser.core.port.SchemaReader;
import org.databasebrowser.core.port.SqlExecutor;
import org.databasebrowser.core.port.Vocabulary;
import org.databasebrowser.sqlite.jdbc.SqliteErrors;
import org.databasebrowser.sqlite.jdbc.SqliteQueries;
import org.sqlite.SQLiteConnection;

final class SqliteAdapter implements AdapterProvider {
    private final SQLiteConnection connection;
    private final boolean readOnly;
    private final SqliteQueries queries;

    SqliteAdapter(SQLiteConnection connection, boolean readOnly) {
        this.connection = connection;
        this.readOnly = readOnly;
        queries = new SqliteQueries(connection);
    }

    @Override
    public boolean checkConnection() {
        try {
            return connection.isValid(1);
        } catch (SQLException e) {
            throw SqliteErrors.connectionFailure(e);
        }
    }

    @Override
    public boolean readOnly() {
        return readOnly;
    }

    @Override
    public SchemaReader schema() {
        throw unsupported();
    }

    @Override
    public SqlExecutor sql() {
        return queries;
    }

    @Override
    public Vocabulary vocabulary() {
        throw unsupported();
    }

    @Override
    public SchemaChange schemaChange() {
        throw unsupported();
    }

    @Override
    public DdlExporter ddlExporter() {
        throw unsupported();
    }

    @Override
    public QueryPlanReader queryPlans() {
        throw unsupported();
    }

    @Override
    public void close() {
        synchronized (connection) {
            try {
                connection.close();
            } catch (SQLException e) {
                throw SqliteErrors.connectionFailure(e);
            }
        }
    }

    private static UnsupportedFeatureException unsupported() {
        return new UnsupportedFeatureException("Операция адаптера SQLite пока не поддерживается");
    }
}
