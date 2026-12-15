package org.databasebrowser.core.application.services;

import java.util.List;
import org.databasebrowser.core.domain.DataType;
import org.databasebrowser.core.domain.columns.GeneratedMode;
import org.databasebrowser.core.domain.constraints.ConstraintKind;
import org.databasebrowser.core.domain.triggers.TriggerEvent;
import org.databasebrowser.core.domain.triggers.TriggerTiming;

public final class VocabularyService {
    private final DatabaseSession session;

    public VocabularyService(DatabaseSession session) {
        this.session = session;
    }

    public List<DataType> availableTypes() {
        return session.execute(adapter -> List.copyOf(adapter.vocabulary().availableDataType()));
    }

    public List<ConstraintKind> availableConstraintKinds() {
        return session.execute(adapter -> List.copyOf(adapter.vocabulary().availableConstraintKind()));
    }

    public List<GeneratedMode> availableGeneratedModes() {
        return session.execute(adapter -> List.copyOf(adapter.vocabulary().availableGeneratedMode()));
    }

    public List<TriggerEvent> availableTriggerEvents() {
        return session.execute(adapter -> List.copyOf(adapter.vocabulary().availableTriggerEvent()));
    }

    public List<TriggerTiming> availableTriggerTimings() {
        return session.execute(adapter -> List.copyOf(adapter.vocabulary().availableTriggerTiming()));
    }
}
