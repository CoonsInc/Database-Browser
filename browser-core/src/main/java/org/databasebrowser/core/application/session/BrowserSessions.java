package org.databasebrowser.core.application.session;

import static org.databasebrowser.core.application.AdapterCalls.call;
import static org.databasebrowser.core.application.AdapterCalls.combine;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.databasebrowser.core.domain.connections.ConnectionParam;
import org.databasebrowser.core.domain.connections.ConnectionValue;
import org.databasebrowser.core.domain.error.ResourceNotFoundException;
import org.databasebrowser.core.domain.error.SessionClosedException;
import org.databasebrowser.core.port.AdapterFactory;
import org.databasebrowser.core.port.TextFilePort;

public final class BrowserSessions implements AutoCloseable {
    private final Map<String, AdapterFactory> adapters;
    private final TextFilePort textFiles;
    private final Map<UUID, UUID> owners = new ConcurrentHashMap<>();
    private final Set<SessionUseCases> sessions = ConcurrentHashMap.newKeySet();
    private final Object shutdown = new Object();
    private int opening;
    private boolean closing;

    public BrowserSessions(Map<String, ? extends AdapterFactory> adapters, TextFilePort textFiles) {
        this.adapters = Map.copyOf(adapters);
        this.textFiles = Objects.requireNonNull(textFiles);
    }

    public Set<String> availableAdapters() {
        return adapters.keySet();
    }

    public List<ConnectionParam> availableParams(String adapter) {
        return call(() -> List.copyOf(factory(adapter).availableParams()));
    }

    public SessionUseCases open(String adapter, String displayName, List<ConnectionValue> values) {
        Objects.requireNonNull(displayName);
        var factory = factory(adapter);
        synchronized (this) {
            checkOpen();
            opening++;
        }

        try {
            var provider = call(() -> Objects.requireNonNull(factory.connect(List.copyOf(values))));
            var session = new SessionUseCases(displayName, provider, textFiles, owners, sessions::remove);
            synchronized (this) {
                sessions.add(session);
                checkOpen();
            }
            return session;
        } finally {
            synchronized (this) {
                opening--;
                notifyAll();
            }
        }
    }

    @Override
    public void close() {
        synchronized (shutdown) {
            List<SessionUseCases> initial;
            synchronized (this) {
                closing = true;
                initial = List.copyOf(sessions);
            }

            initial.forEach(SessionUseCases::beginClose);
            RuntimeException failure = closeSessions(initial, null);
            awaitOpenings();
            var late = sessions.stream().filter(session -> !initial.contains(session)).toList();
            late.forEach(SessionUseCases::beginClose);
            failure = closeSessions(late, failure);
            if (failure != null) {
                throw failure;
            }
            owners.clear();
        }
    }

    private static RuntimeException closeSessions(List<SessionUseCases> batch, RuntimeException failure) {
        for (var session : batch) {
            try {
                session.close();
            } catch (RuntimeException e) {
                failure = combine(failure, e);
            }
        }
        return failure;
    }

    private synchronized void awaitOpenings() {
        boolean interrupted = false;
        while (opening != 0) {
            try {
                wait();
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void checkOpen() {
        if (closing) {
            throw new SessionClosedException("Приложение завершает работу");
        }
    }

    private AdapterFactory factory(String adapter) {
        var factory = adapters.get(Objects.requireNonNull(adapter));
        if (factory == null) {
            throw new ResourceNotFoundException("Неизвестный адаптер");
        }
        return factory;
    }
}
