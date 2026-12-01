package org.databasebrowser.sqlite;

import java.sql.SQLException;
import java.util.EnumSet;
import java.util.Set;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.databasebrowser.core.port.AdapterProvider;
import org.databasebrowser.core.port.Capabilities;
import org.databasebrowser.core.port.DatabaseInfo;
import org.databasebrowser.core.port.DdlExporter;
import org.databasebrowser.core.port.QueryPlanReader;
import org.databasebrowser.core.port.SchemaChange;
import org.databasebrowser.core.port.SchemaReader;
import org.databasebrowser.core.port.SqlExecutor;
import org.databasebrowser.core.port.schema.ChangeKind;
import org.databasebrowser.sqlite.jdbc.SqliteErrors;
import org.databasebrowser.sqlite.jdbc.SqliteQueries;
import org.databasebrowser.sqlite.schema.change.SqliteSchemaChange;
import org.databasebrowser.sqlite.schema.export.SqliteDdlExporter;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaReader;
import org.sqlite.SQLiteConnection;

final class SqliteAdapter implements AdapterProvider {
    private final SQLiteConnection connection;
    private final String description;
    private final boolean readOnly;
    private final Capabilities capabilities;
    private final SqliteQueries queries;
    private final SqliteSchemaReader schema;
    private final SchemaChange changes;
    private final DdlExporter ddl = new SqliteDdlExporter();

    SqliteAdapter(SQLiteConnection connection, String description, boolean readOnly) {
        this.connection = connection;
        this.description = description;
        this.readOnly = readOnly;
        Set<ChangeKind> edits = EnumSet.complementOf(EnumSet.of(ChangeKind.ADD_CONSTRAINT, ChangeKind.DROP_CONSTRAINT));
        capabilities = new Capabilities(readOnly ? Set.of() : edits, true, false, false);
        queries = new SqliteQueries(connection);
        schema = new SqliteSchemaReader(connection);
        changes = new SqliteSchemaChange(connection, schema);
    }

    @Override
    public String description() {
        return description;
    }

    @Override
    public boolean checkConnection() {
        try {
            return connection.isValid(1);
        } catch (SQLException e) {
            throw SqliteErrors.failure(e, ErrorCode.CONNECTION);
        }
    }

    @Override
    public DatabaseInfo databaseInfo() {
        try {
            return new DatabaseInfo("SQLite", connection.getMetaData().getDatabaseProductVersion(), readOnly);
        } catch (SQLException e) {
            throw SqliteErrors.failure(e, ErrorCode.CONNECTION);
        }
    }

    @Override
    public Capabilities capabilities() {
        return capabilities;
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
        try {
            connection.close();
        } catch (SQLException e) {
            throw SqliteErrors.failure(e, ErrorCode.CONNECTION);
        }
    }
}
