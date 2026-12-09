package org.databasebrowser.sqlite;

import java.sql.SQLException;
import org.databasebrowser.core.port.AdapterProvider;
import org.databasebrowser.core.port.DdlExporter;
import org.databasebrowser.core.port.QueryPlanReader;
import org.databasebrowser.core.port.SchemaChange;
import org.databasebrowser.core.port.SchemaReader;
import org.databasebrowser.core.port.SqlExecutor;
import org.databasebrowser.core.port.Vocabulary;
import org.databasebrowser.sqlite.jdbc.SqliteErrors;
import org.databasebrowser.sqlite.jdbc.SqliteQueries;
import org.databasebrowser.sqlite.schema.change.SqliteSchemaChange;
import org.databasebrowser.sqlite.schema.export.SqliteDdlExporter;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaReader;
import org.sqlite.SQLiteConnection;

final class SqliteAdapter implements AdapterProvider {
    private final SQLiteConnection connection;
    private final boolean readOnly;
    private final SqliteQueries queries;
    private final SqliteSchemaReader schema;
    private final SchemaChange changes;
    private final Vocabulary vocabulary = new SqliteVocabulary();
    private final DdlExporter ddl = new SqliteDdlExporter();

    SqliteAdapter(SQLiteConnection connection, boolean readOnly) {
        this.connection = connection;
        this.readOnly = readOnly;
        queries = new SqliteQueries(connection);
        schema = new SqliteSchemaReader(connection);
        changes = new SqliteSchemaChange(connection, schema);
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
        return schema;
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
        return queries;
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
}
