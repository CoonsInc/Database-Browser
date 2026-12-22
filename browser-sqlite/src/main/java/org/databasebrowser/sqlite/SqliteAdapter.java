package org.databasebrowser.sqlite;

import java.sql.SQLException;

import org.databasebrowser.core.port.AdapterProvider;
import org.databasebrowser.core.port.DdlExporter;
import org.databasebrowser.core.port.QueryPlanReader;
import org.databasebrowser.core.port.SchemaChange;
import org.databasebrowser.core.port.SchemaReader;
import org.databasebrowser.core.port.SqlExecutor;
import org.databasebrowser.core.port.Vocabulary;
import org.databasebrowser.core.port.TransactionManager;
import org.databasebrowser.sqlite.jdbc.SqliteErrors;
import org.databasebrowser.sqlite.jdbc.SqliteQueryExecutor;
import org.databasebrowser.sqlite.jdbc.SqliteQueryPlanReader;
import org.databasebrowser.sqlite.schema.change.SqliteSchemaChange;
import org.databasebrowser.sqlite.schema.export.SqliteDdlExporter;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaCatalog;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaReader;

import org.sqlite.SQLiteConnection;

final class SqliteAdapter implements AdapterProvider {

    private static final int VALIDATION_TIMEOUT_SECONDS = 1;

    private final SQLiteConnection connection;
    private final boolean readOnly;

    private final SqliteQueryExecutor queries;
    private final QueryPlanReader queryPlans;

    private final SchemaReader schema;
    private final SchemaChange changes;

    private final Vocabulary vocabulary = new SqliteVocabulary();
    private final DdlExporter ddl = new SqliteDdlExporter();

    SqliteAdapter(SQLiteConnection connection, boolean readOnly) {
        this.connection = connection;
        this.readOnly = readOnly;

        var catalog = new SqliteSchemaCatalog(connection);
        queries = new SqliteQueryExecutor(connection, catalog);
        queryPlans = new SqliteQueryPlanReader(connection);

        schema = new SqliteSchemaReader(connection, catalog);
        changes = new SqliteSchemaChange(connection, catalog);
    }

    @Override
    public boolean checkConnection() {
        try {
            return connection.isValid(VALIDATION_TIMEOUT_SECONDS);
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
        return schema;
    }

    @Override
    public TransactionManager transactions() {
        return queries.transactions();
    }

    @Override
    public SqlExecutor sql() {
        return queries;
    }

    @Override
    public Vocabulary vocabulary() {
        return vocabulary;
    }

    @Override
    public SchemaChange schemaChange() {
        return changes;
    }

    @Override
    public DdlExporter ddlExporter() {
        return ddl;
    }

    @Override
    public QueryPlanReader queryPlans() {
        return queryPlans;
    }

    @Override
    public void close() {
        synchronized (connection) {
            try (connection) {
                queries.close();
            } catch (SQLException e) {
                throw SqliteErrors.connectionFailure(e);
            }
        }
    }
}
