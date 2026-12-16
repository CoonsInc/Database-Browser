package org.databasebrowser.core.application.services;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import org.databasebrowser.core.application.DatabaseServices;
import org.databasebrowser.core.domain.connections.ConnectionParam;
import org.databasebrowser.core.domain.connections.ConnectionValue;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.SessionClosedException;
import org.databasebrowser.core.port.AdapterFactory;
import org.databasebrowser.core.port.ResultStorage;
import org.databasebrowser.core.port.TextFilePort;

public final class ConnectionService implements AutoCloseable {
    private final Map<String, AdapterFactory> adapters;
    private final TextFilePort textFiles;
    private final Supplier<ResultStorage> storageFactory;
    private DatabaseServices current;
    private boolean closed;

    public ConnectionService(Map<String, ? extends AdapterFactory> adapters, TextFilePort textFiles) {
        this(adapters, textFiles, ResultStorage::unavailable);
    }

    public ConnectionService(Map<String, ? extends AdapterFactory> adapters, TextFilePort textFiles,
        Supplier<ResultStorage> storageFactory) {
        this.storageFactory = Objects.requireNonNull(storageFactory);
        this.adapters = Map.copyOf(adapters);
        this.textFiles = Objects.requireNonNull(textFiles);
    }

    public Set<String> availableAdapters() {
        return adapters.keySet();
    }

    public List<ConnectionParam> availableParams(String adapter) {
        return List.copyOf(factory(adapter).availableParams());
    }

    public synchronized DatabaseServices open(String adapter, String displayName, List<ConnectionValue> values) {
        if (closed) {
            throw new SessionClosedException("Приложение завершает работу");
        }
        if (current != null && !current.isClosed()) {
            throw new ConflictException("Сначала закройте текущее подключение");
        }

        Objects.requireNonNull(displayName);
        var provider = factory(adapter).connect(List.copyOf(values));
        current = new DatabaseServices(displayName, adapter, provider, textFiles, storageFactory);
        return current;
    }

    @Override
    public synchronized void close() {
        closed = true;
        if (current != null) {
            current.close();
            current = null;
        }
    }

    private AdapterFactory factory(String adapter) {
        var factory = adapters.get(Objects.requireNonNull(adapter));
        if (factory == null) {
            throw new InvalidInputException("Неизвестный адаптер");
        }
        return factory;
    }
}
