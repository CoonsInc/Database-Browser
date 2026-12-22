package org.databasebrowser.core.application;

import java.util.function.Supplier;
import org.databasebrowser.core.application.services.TransactionService;
import org.databasebrowser.core.application.services.DatabaseSession;
import org.databasebrowser.core.application.services.SchemaService;
import org.databasebrowser.core.application.services.SqlService;
import org.databasebrowser.core.application.services.VocabularyService;
import org.databasebrowser.core.port.AdapterProvider;
import org.databasebrowser.core.port.ResultStorage;
import org.databasebrowser.core.port.TextFilePort;

public final class DatabaseServices implements AutoCloseable {
    private final String displayName;
    private final String adapterName;
    private final DatabaseSession session;
    private final TransactionService transactions;
    private final SqlService sql;
    private final SchemaService schema;
    private final VocabularyService vocabulary;

    public DatabaseServices(String displayName, String adapterName, AdapterProvider provider, TextFilePort textFiles) {
        this(displayName, adapterName, provider, textFiles, ResultStorage::unavailable);
    }

    public DatabaseServices(String displayName, String adapterName, AdapterProvider provider,
        TextFilePort textFiles, Supplier<ResultStorage> storageFactory) {
        this.displayName = displayName;
        this.adapterName = adapterName;
        session = new DatabaseSession(provider);
        transactions = new TransactionService(session);
        sql = new SqlService(session, storageFactory);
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

    public TransactionService transactions() {
        return transactions;
    }

    public record CloseReport(boolean rolledBack) {}

    public CloseReport closeWithReport() {
        return new CloseReport(session.closeWithReport());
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
