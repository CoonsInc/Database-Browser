package org.databasebrowser.core.application.schema;

import static org.databasebrowser.core.domain.error.Errors.error;

import java.util.List;
import java.util.Objects;
import org.databasebrowser.core.application.session.SessionRegistry;
import org.databasebrowser.core.application.session.SessionRegistry.SessionState;
import org.databasebrowser.core.domain.change.ApplyResult;
import org.databasebrowser.core.domain.change.plan.Preparation;
import org.databasebrowser.core.domain.change.request.ChangeRequest;
import org.databasebrowser.core.domain.connection.SupportedType;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.databasebrowser.core.domain.export.Ddl;
import org.databasebrowser.core.domain.export.DdlOptions;
import org.databasebrowser.core.domain.export.Target;
import org.databasebrowser.core.domain.export.TextOptions;
import org.databasebrowser.core.domain.id.ChangePlanId;
import org.databasebrowser.core.domain.id.ObjectId;
import org.databasebrowser.core.domain.id.SessionId;
import org.databasebrowser.core.domain.schema.Definition;
import org.databasebrowser.core.domain.schema.Dependencies;
import org.databasebrowser.core.domain.schema.SchemaObject;
import org.databasebrowser.core.domain.schema.SchemaSnapshot;
import org.databasebrowser.core.port.TextFilePort;

/** Читает и изменяет схему одного подключения, готовит её экспорт. */
public final class SchemaService {
    private final SessionId sessionId;
    private final Factory shared;

    private SchemaService(SessionId sessionId, Factory shared) {
        this.sessionId = sessionId;
        this.shared = shared;
    }

    /** Получает типы для редактора колонок выбранной сессии. */
    public List<SupportedType> supportedTypes() {
        return shared.sessions.work(sessionId, state -> List.copyOf(state.ports().info().getSupportedTypes(sessionId)));
    }

    /** Читает согласованный снимок схемы. */
    public SchemaSnapshot readSchema() {
        return shared.sessions.work(sessionId, SchemaService::snapshot);
    }

    /** Возвращает определение объекта своей сессии. */
    public Definition readObjectDefinition(ObjectId object) {
        checkOwner(sessionId, object);
        return shared.sessions.work(sessionId, state -> state.ports().schema().readObjectDefinition(sessionId, object));
    }

    /** Находит связи объекта с остальной схемой. */
    public Dependencies findDependencies(ObjectId object) {
        checkOwner(sessionId, object);
        return shared.sessions.work(sessionId, state -> state.ports().schema().findDependencies(sessionId, object));
    }

    /** Готовит план изменения для предпросмотра. */
    public Preparation prepareChange(ChangeRequest request) {
        return shared.sessions.work(sessionId, state -> shared.changes.prepareChange(state, request));
    }

    /** Применяет ранее подготовленный план. */
    public ApplyResult applyChange(ChangePlanId planId) {
        return shared.sessions.work(sessionId, state -> shared.changes.applyChange(state, planId));
    }

    /** Готовит предпросмотр DDL. */
    public Ddl previewDdl(DdlOptions options) {
        return shared.sessions.work(sessionId, state -> shared.ddl.previewDdl(state, options));
    }

    /** Готовит актуальный DDL и записывает его. */
    public Ddl saveDdl(DdlOptions options, Target target, TextOptions textOptions) {
        Ddl preview = previewDdl(options);
        saveDdlPreview(preview, target, textOptions);
        return preview;
    }

    /** Сохраняет текст показанного предпросмотра. */
    public void saveDdlPreview(Ddl preview, Target target, TextOptions options) {
        shared.ddl.saveDdlPreview(preview, target, options);
    }

    /** Создаёт сервисы с общим учётом планов изменений. */
    public static final class Factory {
        private final SessionRegistry sessions;
        private final SchemaChanges changes = new SchemaChanges();
        private final DdlExport ddl;

        public Factory(SessionRegistry sessions, TextFilePort textFiles) {
            this.sessions = Objects.requireNonNull(sessions);
            ddl = new DdlExport(Objects.requireNonNull(textFiles));
            this.sessions.onSessionClosed(changes::releaseSession);
        }

        /** Даёт дереву и редактору операции выбранного подключения. */
        public SchemaService forSession(SessionId sessionId) {
            sessions.requireKnown(sessionId);
            return new SchemaService(sessionId, this);
        }
    }

    /** Проверяет принадлежность объекта сессии. */
    static void checkOwner(SessionId session, ObjectId object) {
        if (object == null) {
            throw error(ErrorCode.INVALID_INPUT, "Object is required");
        }
        if (!object.session().equals(session)) {
            throw error(ErrorCode.WRONG_SESSION, "Object belongs to another session");
        }
    }

    /** Проверяет сессию и диалект полученного снимка. */
    static SchemaSnapshot snapshot(SessionState state) {
        SchemaSnapshot snapshot = state.ports().schema().readSchema(state.session().id());
        if (!snapshot.session().equals(state.session().id())
            || !snapshot.dialect().equals(state.session().info().dialect())) {
            throw error(ErrorCode.INTERNAL, "Invalid snapshot provenance");
        }

        for (SchemaObject object : snapshot.objects()) {
            checkOwner(state.session().id(), object.id());
        }
        return snapshot;
    }
}
