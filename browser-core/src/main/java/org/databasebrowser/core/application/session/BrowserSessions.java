package org.databasebrowser.core.application.session;

import java.util.Collection;
import java.util.List;
import org.databasebrowser.core.application.schema.SchemaService;
import org.databasebrowser.core.application.sql.SqlService;
import org.databasebrowser.core.domain.connection.Session;
import org.databasebrowser.core.domain.connection.Settings;
import org.databasebrowser.core.port.AdapterProvider;
import org.databasebrowser.core.port.TextFilePort;

/** Открывает подключения и собирает для каждого его операции. */
public final class BrowserSessions implements AutoCloseable {
    private final SessionRegistry registry;
    private final SqlService.Factory sql;
    private final SchemaService.Factory schema;

    /** Создаёт реестр и фабрики операций подключений. */
    public BrowserSessions(Collection<? extends AdapterProvider<?>> adapters, TextFilePort textFiles) {
        registry = new SessionRegistry(adapters);
        sql = new SqlService.Factory(registry);
        schema = new SchemaService.Factory(registry, textFiles);
    }

    /** Открывает подключение и привязывает операции к его идентификатору. */
    public SessionUseCases open(Settings<?> settings) {
        Session session = registry.connect(settings);
        return new SessionUseCases(registry, session, sql.forSession(session.id()),
            schema.forSession(session.id()));
    }

    /** Возвращает сведения об открытых подключениях. */
    public List<Session> list() {
        return registry.list();
    }

    /** Закрывает подключения при завершении приложения. */
    @Override
    public void close() {
        registry.close();
    }
}
