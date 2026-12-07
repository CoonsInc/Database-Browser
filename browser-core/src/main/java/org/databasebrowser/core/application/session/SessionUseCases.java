package org.databasebrowser.core.application.session;

import static org.databasebrowser.core.application.AdapterCalls.call;
import static org.databasebrowser.core.application.AdapterCalls.combine;
import static org.databasebrowser.core.application.AdapterCalls.run;

import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.databasebrowser.core.application.schema.SchemaService;
import org.databasebrowser.core.application.sql.SqlService;
import org.databasebrowser.core.domain.connections.Capabilities;
import org.databasebrowser.core.domain.connections.DatabaseInfo;
import org.databasebrowser.core.domain.error.ResourceNotFoundException;
import org.databasebrowser.core.domain.error.SessionClosedException;
import org.databasebrowser.core.domain.error.WrongSessionException;
import org.databasebrowser.core.port.AdapterProvider;
import org.databasebrowser.core.port.TextFilePort;

public final class SessionUseCases implements AutoCloseable {
    private final UUID id = UUID.randomUUID();
    private final Object lock = new Object();
    private final String displayName;
    private final AdapterProvider provider;
    private final Map<UUID, UUID> owners;
    private final Consumer<SessionUseCases> onClose;
    private final SqlService sql;
    private final SchemaService schema;
    private volatile boolean closing;
    private boolean providerClosed;
    private boolean closed;

    SessionUseCases(String displayName, AdapterProvider provider, TextFilePort textFiles,
        Map<UUID, UUID> owners, Consumer<SessionUseCases> onClose) {
        this.displayName = displayName;
        this.provider = provider;
        this.owners = owners;
        this.onClose = onClose;
        sql = new SqlService(this, () -> provider.sql(), () -> provider.queryPlans());
        schema = new SchemaService(this, provider, textFiles);
    }

    public UUID id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public String description() {
        var info = databaseInfo();
        return info.version().isBlank() ? info.product() : info.product() + " " + info.version();
    }

    public boolean checkConnection() {
        return work(provider::checkConnection);
    }

    public DatabaseInfo databaseInfo() {
        return work(provider::databaseInfo);
    }

    public Capabilities capabilities() {
        return work(provider::capabilities);
    }

    public SqlService sql() {
        return sql;
    }

    public SchemaService schema() {
        return schema;
    }

    public UUID newId() {
        checkOpen();
        UUID key;
        do {
            key = UUID.randomUUID();
        } while (owners.putIfAbsent(key, id) != null);
        return key;
    }

    public void checkOwner(UUID key) {
        UUID owner = key == null ? null : owners.get(key);
        if (owner == null) {
            throw new ResourceNotFoundException("Операция, результат или план не найдены");
        }
        if (!id.equals(owner)) {
            throw new WrongSessionException("Объект принадлежит другому подключению");
        }
    }

    public <T> T work(Supplier<T> operation) {
        synchronized (lock) {
            checkOpen();
            return call(operation);
        }
    }

    public boolean isClosing() {
        return closing;
    }

    void beginClose() {
        closing = true;
    }

    @Override
    public void close() {
        beginClose();
        synchronized (lock) {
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
                    run(provider::close);
                    providerClosed = true;
                } catch (RuntimeException e) {
                    failure = combine(failure, e);
                }
            }

            if (failure != null) {
                throw failure;
            }
            closed = true;
            onClose.accept(this);
        }
    }

    private void checkOpen() {
        if (closing) {
            throw new SessionClosedException("Подключение закрывается или закрыто");
        }
    }
}
