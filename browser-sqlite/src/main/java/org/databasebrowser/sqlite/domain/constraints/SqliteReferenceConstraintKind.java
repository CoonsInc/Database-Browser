package org.databasebrowser.sqlite.domain.constraints;

import java.util.List;

import org.databasebrowser.core.domain.constraints.ReferenceConstraintKind;
import org.databasebrowser.core.domain.constraints.ReferenceDetail;

record SqliteReferenceConstraintKind(ReferenceDetail detail)
    implements SqliteConstraintKind, ReferenceConstraintKind {

    @Override
    public String type() {
        return "FOREIGN KEY";
    }

    @Override
    public SqliteReferenceConstraintKind withReference(
        String table,
        List<String> columns,
        List<String> referencedColumns
    ) {
        return new SqliteReferenceConstraintKind(new ReferenceDetail(table, columns, referencedColumns));
    }
}
