package org.databasebrowser.core.application;

import static org.databasebrowser.core.application.CleanupFailures.combine;

import java.util.Objects;
import org.databasebrowser.core.application.services.SchemaService;
import org.databasebrowser.core.application.services.SqlService;
import org.databasebrowser.core.domain.error.SessionClosedException;
import org.databasebrowser.core.port.AdapterProvider;
import org.databasebrowser.core.port.TextFilePort;

public final class DatabaseServices implements AutoCloseable {
    private final String displayName;
    private final String adapterName;
    private final AdapterProvider provider;
    private final SqlService sql;
    private final SchemaService schema;
    private volatile boolean closing;
    private volatile boolean closed;
    private boolean providerClosed;

    public DatabaseServices(String displayName, String adapterName, AdapterProvider provider, TextFilePort textFiles) {
        this.displayName = displayName;
        this.adapterName = adapterName;
        this.provider = Objects.requireNonNull(provider);
        sql = new SqlService(this, provider);
        schema = new SchemaService(this, provider, textFiles);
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
        // Отмена должна быть видна запросу до освобождения захваченного им монитора.
        closing = true;
        synchronized (this) {
            if (closed) {
                return;
            }

            RuntimeException failure = null;
            try {
                sql.closeResources();
            } catch (RuntimeException e) {
                failure = e;
            }
            schema.clearPlans();
            if (!providerClosed) {
                try {
                    provider.close();
                    providerClosed = true;
                } catch (RuntimeException e) {
                    failure = combine(failure, e);
                }
            }

            if (failure != null) {
                throw failure;
            }
            closed = true;
        }
    }
}
