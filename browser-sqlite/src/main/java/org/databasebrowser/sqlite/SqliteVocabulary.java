package org.databasebrowser.sqlite;

import java.util.List;

import org.databasebrowser.core.domain.DataType;
import org.databasebrowser.core.domain.columns.GeneratedMode;
import org.databasebrowser.core.domain.constraints.ConstraintKind;
import org.databasebrowser.core.domain.triggers.TriggerEventKind;
import org.databasebrowser.core.domain.triggers.TriggerTiming;
import org.databasebrowser.core.port.Vocabulary;
import org.databasebrowser.sqlite.domain.columns.SqliteDataType;
import org.databasebrowser.sqlite.domain.columns.SqliteGeneratedMode;
import org.databasebrowser.sqlite.domain.constraints.SqliteConstraintKind;
import org.databasebrowser.sqlite.domain.triggers.SqliteTriggerEvent;
import org.databasebrowser.sqlite.domain.triggers.SqliteTriggerTiming;

public final class SqliteVocabulary implements Vocabulary {

    private static final List<DataType> DATA_TYPES = List.of(SqliteDataType.values());

    private static final List<ConstraintKind> CONSTRAINT_KINDS = List.of(
        SqliteConstraintKind.PRIMARY_KEY,
        SqliteConstraintKind.UNIQUE,
        SqliteConstraintKind.CHECK,
        SqliteConstraintKind.FOREIGN_KEY
    );

    private static final List<GeneratedMode> GENERATED_MODES = List.of(SqliteGeneratedMode.values());

    private static final List<TriggerEventKind> TRIGGER_EVENT_KINDS =
        List.of(SqliteTriggerEvent.Kind.values());

    private static final List<TriggerTiming> TRIGGER_TIMINGS = List.of(SqliteTriggerTiming.values());

    @Override
    public List<DataType> availableDataType() {
        return DATA_TYPES;
    }

    @Override
    public List<ConstraintKind> availableConstraintKind() {
        return CONSTRAINT_KINDS;
    }

    @Override
    public List<GeneratedMode> availableGeneratedMode() {
        return GENERATED_MODES;
    }

    @Override
    public List<TriggerEventKind> availableTriggerEventKind() {
        return TRIGGER_EVENT_KINDS;
    }

    @Override
    public List<TriggerTiming> availableTriggerTiming() {
        return TRIGGER_TIMINGS;
    }
}
