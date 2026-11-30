package org.databasebrowser.core.port;

import org.databasebrowser.core.domain.export.Ddl;
import org.databasebrowser.core.domain.export.DdlOptions;
import org.databasebrowser.core.domain.schema.SchemaSnapshot;

/** Сохраняет исходный диалект и предупреждает о неполных определениях и зависимостях. */
public interface DdlExportPort {
    Ddl generateDdl(SchemaSnapshot schemaSnapshot, DdlOptions options);
}
