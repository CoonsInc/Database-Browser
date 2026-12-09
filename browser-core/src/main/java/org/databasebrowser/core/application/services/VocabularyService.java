package org.databasebrowser.core.application.services;

import java.util.List;
import org.databasebrowser.core.application.DatabaseServices;
import org.databasebrowser.core.domain.DataType;
import org.databasebrowser.core.domain.columns.GeneratedMode;
import org.databasebrowser.core.domain.constraints.ConstraintKind;
import org.databasebrowser.core.domain.triggers.TriggerEvent;
import org.databasebrowser.core.domain.triggers.TriggerTiming;
import org.databasebrowser.core.port.AdapterProvider;

public final class VocabularyService {
    private final DatabaseServices connection;
    private final AdapterProvider adapter;

    public VocabularyService(DatabaseServices connection, AdapterProvider adapter) {
        this.connection = connection;
        this.adapter = adapter;
    }

    public List<DataType> availableTypes() {
        synchronized (connection) {
            connection.checkOpen();
            return List.copyOf(adapter.vocabulary().availableDataType());
        }
    }

    public List<ConstraintKind> availableConstraintKinds() {
        synchronized (connection) {
            connection.checkOpen();
            return List.copyOf(adapter.vocabulary().availableConstraintKind());
        }
    }

    public List<GeneratedMode> availableGeneratedModes() {
        synchronized (connection) {
            connection.checkOpen();
            return List.copyOf(adapter.vocabulary().availableGeneratedMode());
        }
    }

    public List<TriggerEvent> availableTriggerEvents() {
        synchronized (connection) {
            connection.checkOpen();
            return List.copyOf(adapter.vocabulary().availableTriggerEvent());
        }
    }

    public List<TriggerTiming> availableTriggerTimings() {
        synchronized (connection) {
            connection.checkOpen();
            return List.copyOf(adapter.vocabulary().availableTriggerTiming());
        }
    }
}
