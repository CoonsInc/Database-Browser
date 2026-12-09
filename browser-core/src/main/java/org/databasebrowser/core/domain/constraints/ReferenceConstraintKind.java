package org.databasebrowser.core.domain.constraints;

import java.util.List;

public non-sealed interface ReferenceConstraintKind extends ConstraintKind {
    @Override
    ReferenceDetail detail();

    ReferenceConstraintKind withReference(String table, List<String> columns, List<String> referencedColumns);
}
