package org.databasebrowser.core.port;

import java.util.List;
import org.databasebrowser.core.domain.ChangePlan;
import org.databasebrowser.core.domain.DataType;
import org.databasebrowser.core.domain.constraints.ConstraintKind;
import org.databasebrowser.core.domain.schema.change.SchemaEdit;

public interface SchemaChange {
    List<DataType> availableTypes();

    List<ConstraintKind> availableConstraintKinds();

    ChangePlan prepare(SchemaEdit edit);

    /** Применяет план после проверки ревизии {@link SchemaReader#revision()} под защитой движка. */
    void apply(ChangePlan plan, Object expectedRevision);
}
