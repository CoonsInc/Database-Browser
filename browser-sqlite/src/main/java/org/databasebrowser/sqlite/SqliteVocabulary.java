package org.databasebrowser.sqlite;

import java.util.List;
import java.util.stream.Stream;
import org.databasebrowser.core.domain.DataType;
import org.databasebrowser.core.domain.columns.GeneratedMode;
import org.databasebrowser.core.domain.constraints.ConstraintKind;
import org.databasebrowser.core.domain.triggers.TriggerEvent;
import org.databasebrowser.core.domain.triggers.TriggerTiming;
import org.databasebrowser.core.port.Vocabulary;
import org.databasebrowser.sqlite.domain.SqliteConstraintKind;
import org.databasebrowser.sqlite.domain.SqliteTriggerEvent;

public final class SqliteVocabulary implements Vocabulary {
    private static final List<DataType> TYPES = Stream.of("INTEGER", "INT", "REAL", "TEXT", "BLOB", "NUMERIC", "ANY")
        .<DataType>map(name -> () -> name).toList();

    public static boolean hasStandardType(String name) {
        return TYPES.stream().anyMatch(type -> type.name().equals(name));
    }

    @Override
    public List<DataType> availableDataType() {
        return TYPES;
    }

    @Override
    public List<ConstraintKind> availableConstraintKind() {
        return List.of(SqliteConstraintKind.PRIMARY_KEY, SqliteConstraintKind.UNIQUE,
            SqliteConstraintKind.CHECK, SqliteConstraintKind.FOREIGN_KEY);
    }

    @Override
    public List<GeneratedMode> availableGeneratedMode() {
        return List.of(() -> "VIRTUAL", () -> "STORED");
    }

    @Override
    public List<TriggerEvent> availableTriggerEvent() {
        return List.of(new SqliteTriggerEvent("INSERT", List.of()),
            new SqliteTriggerEvent("UPDATE", List.of()),
            new SqliteTriggerEvent("DELETE", List.of()));
    }

    @Override
    public List<TriggerTiming> availableTriggerTiming() {
        return List.of(() -> "BEFORE", () -> "AFTER", () -> "INSTEAD OF");
    }
}
