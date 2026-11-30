package org.databasebrowser.sqlite;

import static org.databasebrowser.core.domain.error.Errors.error;

import org.databasebrowser.core.domain.change.ApplyResult;
import org.databasebrowser.core.domain.change.plan.PreparedChange;
import org.databasebrowser.core.domain.change.request.ChangeRequest;
import org.databasebrowser.core.domain.connection.IdentifierRules;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.databasebrowser.core.domain.id.AdapterId;
import org.databasebrowser.core.domain.id.SessionId;
import org.databasebrowser.core.port.AdapterProvider;
import org.databasebrowser.core.port.SchemaChangePort;

/** Создаёт независимый набор SQLite-портов для каждого подключения. */
public final class SqliteAdapterProvider implements AdapterProvider<SqliteOptions> {
    public static final AdapterId ID = new AdapterId("sqlite");

    private static final SchemaChangePort SCHEMA_CHANGES = new SchemaChangePort() {
        @Override
        public PreparedChange prepareChange(SessionId sessionId, ChangeRequest request) {
            throw error(ErrorCode.UNSUPPORTED, "SQLite schema change plans are not implemented");
        }

        @Override
        public ApplyResult applyChange(SessionId sessionId, PreparedChange plan) {
            throw error(ErrorCode.UNSUPPORTED, "SQLite schema change plans are not implemented");
        }
    };

    @Override
    public AdapterId id() {
        return ID;
    }

    @Override
    public Class<SqliteOptions> optionsType() {
        return SqliteOptions.class;
    }

    @Override
    public IdentifierRules identifierRules() {
        return SqliteSql::sameIdentifier;
    }

    @Override
    public AdapterPorts<SqliteOptions> ports() {
        var session = new SqliteSession();

        return new AdapterPorts<>(session, session, new SqliteSchemaReader(session), SCHEMA_CHANGES,
            session.queries(), (id, request, mode) -> {
                throw error(ErrorCode.UNSUPPORTED, "SQLite query plans are not implemented");
            }, (snapshot, options) -> {
                throw error(ErrorCode.UNSUPPORTED, "SQLite DDL export is not implemented");
            });
    }
}
