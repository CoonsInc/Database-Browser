package org.databasebrowser.core.application;

import org.databasebrowser.core.application.services.DatabaseSession;
import org.databasebrowser.core.application.services.SchemaService;
import org.databasebrowser.core.application.services.SqlService;
import org.databasebrowser.core.application.services.VocabularyService;
import org.databasebrowser.core.port.AdapterProvider;
import org.databasebrowser.core.port.TextFilePort;

public final class DatabaseServices implements AutoCloseable {
    private final String displayName;
    private final String adapterName;
    private final DatabaseSession session;
    private final SqlService sql;
    private final SchemaService schema;
    private final VocabularyService vocabulary;

    public DatabaseServices(String displayName, String adapterName, AdapterProvider provider, TextFilePort textFiles) {
        this.displayName = displayName;
        this.adapterName = adapterName;
        session = new DatabaseSession(provider);
        sql = new SqlService(session);
        schema = new SchemaService(session, textFiles);
        vocabulary = new VocabularyService(session);
    }

    public String displayName() {
        return displayName;
    }

    public String adapterName() {
        return adapterName;
    }

    public boolean checkConnection() {
        return session.checkConnection();
    }

    public SqlService sql() {
        return sql;
    }

    public SchemaService schema() {
        return schema;
    }

    public VocabularyService vocabulary() {
        return vocabulary;
    }

    public boolean readOnly() {
        return session.readOnly();
    }

    public boolean isClosing() {
        return session.isClosing();
    }

    public boolean isClosed() {
        return session.isClosed();
    }

    @Override
    public void close() {
        session.close();
    }
}
