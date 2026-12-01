package org.databasebrowser.core.port;

import java.util.List;
import org.databasebrowser.core.domain.DataType;
import org.databasebrowser.core.domain.constraints.ConstraintKind;
import org.databasebrowser.core.port.schema.PreparedChange;
import org.databasebrowser.core.port.schema.SchemaEdit;

public interface SchemaChange {
    List<DataType> availableTypes();

    List<ConstraintKind> availableConstraintKinds();

    PreparedChange prepare(SchemaEdit edit);
}
