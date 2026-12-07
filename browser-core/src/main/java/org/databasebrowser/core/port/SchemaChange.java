package org.databasebrowser.core.port;

import org.databasebrowser.core.domain.ChangePlan;
import org.databasebrowser.core.domain.schema.change.SchemaEdit;

public interface SchemaChange {
    ChangePlan prepare(SchemaEdit edit);

    /** Применяет план после проверки ревизии {@link SchemaReader#revision()} под защитой движка. */
    void apply(ChangePlan plan, Object expectedRevision);
}
