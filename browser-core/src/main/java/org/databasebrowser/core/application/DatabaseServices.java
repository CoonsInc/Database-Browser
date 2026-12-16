package org.databasebrowser.core.application;

import java.util.Objects;
import java.util.function.Supplier;
import org.databasebrowser.core.application.services.SchemaService;
import org.databasebrowser.core.application.services.SqlCursorService;
import org.databasebrowser.core.application.services.SqlService;
import org.databasebrowser.core.application.services.VocabularyService;
import org.databasebrowser.core.domain.error.SessionClosedException;
import org.databasebrowser.core.port.AdapterProvider;
import org.databasebrowser.core.port.ResultStorage;
import org.databasebrowser.core.port.TextFilePort;

public final class DatabaseServices implements AutoCloseable {
    private final String displayName;
    private final String adapterName;
    private final AdapterProvider provider;
    private final SqlService sql;
    private final SqlCursorService cursors;
    private final SchemaService schema;
    private final VocabularyService vocabulary;
    private volatile boolean closing;
    private volatile boolean closed;
    private boolean providerClosed;

    public DatabaseServices(String displayName, String adapterName, AdapterProvider provider, TextFilePort textFiles) {
        this(displayName, adapterName, provider, textFiles, ResultStorage::unavailable);
    }

    public DatabaseServices(String displayName, String adapterName, AdapterProvider provider,
        TextFilePort textFiles, Supplier<ResultStorage> storageFactory) {
        this.displayName = displayName;
        this.adapterName = adapterName;
        this.provider = Objects.requireNonNull(provider);
        cursors = new SqlCursorService(this);
        sql = new SqlService(this, provider, cursors, storageFactory);
        schema = new SchemaService(this, provider, textFiles);
        vocabulary = new VocabularyService(this, provider);
    }

    public String displayName() {
        return displayName;
    }

    public String adapterName() {
        return adapterName;
    }

    public synchronized boolean checkConnection() {
        checkOpen();
        return provider.checkConnection();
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

    public synchronized boolean readOnly() {
        checkOpen();
        return provider.readOnly();
    }

    public boolean isClosing() {
        return closing;
    }

    public boolean isClosed() {
        return closed;
    }

    public void checkOpen() {
        if (closing) {
            throw new SessionClosedException("Подключение закрывается или закрыто");
        }
    }

    @Override
    public void close() {
        closing = true;
        synchronized (this) {
            if (closed) {
                return;
            }

            RuntimeException failure = null;
            try {
                cursors.close();
            } catch (RuntimeException e) {
                failure = e;
            }
            if (!providerClosed) {
                try {
                    provider.close();
                    providerClosed = true;
                } catch (RuntimeException e) {
                    if (failure == null) {
                        failure = e;
                    } else if (failure != e) {
                        failure.addSuppressed(e);
                    }
                }
            }

            if (failure != null) {
                throw failure;
            }
            closed = true;
        }
    }
}
