package org.databasebrowser.core.application.schema;

import static org.databasebrowser.core.application.AdapterCalls.safelyRun;
import static org.databasebrowser.core.application.schema.SchemaService.checkOwner;
import static org.databasebrowser.core.application.schema.SchemaService.snapshot;
import static org.databasebrowser.core.domain.error.Errors.error;

import org.databasebrowser.core.application.session.SessionRegistry.SessionState;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.databasebrowser.core.domain.export.Ddl;
import org.databasebrowser.core.domain.export.DdlOptions;
import org.databasebrowser.core.domain.export.Target;
import org.databasebrowser.core.domain.export.TextOptions;
import org.databasebrowser.core.domain.id.ObjectId;
import org.databasebrowser.core.domain.schema.SchemaSnapshot;
import org.databasebrowser.core.port.TextFilePort;

/** Формирует DDL из снимка и сохраняет показанный SQL. */
final class DdlExport {
    private final TextFilePort textFiles;

    DdlExport(TextFilePort textFiles) {
        this.textFiles = textFiles;
    }

    /** Готовит SQL для выбранных объектов или всей схемы. */
    Ddl previewDdl(SessionState state, DdlOptions options) {
        if (options == null || options.dependencies() == null
            || options.wholeSchema() != options.selected().isEmpty()) {
            throw error(ErrorCode.INVALID_INPUT, "Select whole schema or a nonempty object set");
        }

        SchemaSnapshot snapshot = snapshot(state);
        for (ObjectId object : options.selected()) {
            checkOwner(state.session().id(), object);
            if (snapshot.objects().stream().noneMatch(candidate -> candidate.id().equals(object))) {
                throw error(ErrorCode.NOT_FOUND, "Selected export object not found");
            }
        }

        return state.ports().ddl().generateDdl(snapshot, options);
    }

    /** Сохраняет текст уже показанного предпросмотра. */
    void saveDdlPreview(Ddl preview, Target target, TextOptions options) {
        if (preview == null || target == null || options == null || options.charset() == null) {
            throw error(ErrorCode.INVALID_INPUT, "DDL, target and text options are required");
        }
        safelyRun(() -> textFiles.writeText(target, preview.sql(), options));
    }
}
