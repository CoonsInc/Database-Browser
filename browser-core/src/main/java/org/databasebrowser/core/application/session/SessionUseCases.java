package org.databasebrowser.core.application.session;

import org.databasebrowser.core.application.schema.SchemaService;
import org.databasebrowser.core.application.sql.SqlService;
import org.databasebrowser.core.domain.connection.Capabilities;
import org.databasebrowser.core.domain.connection.DatabaseInfo;
import org.databasebrowser.core.domain.connection.Session;

/** Предоставляет операции одного открытого подключения. */
public final class SessionUseCases implements AutoCloseable {
    private final SessionRegistry registry;
    private final Session session;
    private final SqlService sql;
    private final SchemaService schema;

    SessionUseCases(SessionRegistry registry, Session session, SqlService sql, SchemaService schema) {
        this.registry = registry;
        this.session = session;
        this.sql = sql;
        this.schema = schema;
    }

    /** Возвращает сведения, полученные при подключении. */
    public Session session() {
        return session;
    }

    public SqlService sql() {
        return sql;
    }

    public SchemaService schema() {
        return schema;
    }

    /** Проверяет связь с СУБД. */
    public boolean checkConnection() {
        return registry.checkConnection(session.id());
    }

    /** Запрашивает актуальные сведения о СУБД. */
    public DatabaseInfo databaseInfo() {
        return registry.databaseInfo(session.id());
    }

    /** Запрашивает доступные операции адаптера. */
    public Capabilities capabilities() {
        return registry.capabilities(session.id());
    }

    /** Отключает базу и освобождает ресурсы всех её вкладок. */
    @Override
    public void close() {
        registry.disconnect(session.id());
    }
}
