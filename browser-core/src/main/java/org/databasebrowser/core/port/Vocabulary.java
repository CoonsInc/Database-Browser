package org.databasebrowser.core.port;

import java.util.List;
import org.databasebrowser.core.domain.DataType;
import org.databasebrowser.core.domain.columns.GeneratedMode;
import org.databasebrowser.core.domain.constraints.ConstraintKind;
import org.databasebrowser.core.domain.triggers.TriggerEvent;
import org.databasebrowser.core.domain.triggers.TriggerTiming;

/** Списки вариантов диалекта для выбора в формах. */
public interface Vocabulary {
    List<DataType> availableDataType();

    List<ConstraintKind> availableConstraintKind();

    List<GeneratedMode> availableGeneratedMode();

    List<TriggerEvent> availableTriggerEvent();

    List<TriggerTiming> availableTriggerTiming();
}
