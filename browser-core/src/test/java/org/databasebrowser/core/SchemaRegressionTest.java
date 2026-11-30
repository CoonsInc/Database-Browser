package org.databasebrowser.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.databasebrowser.core.application.ChangeValidator;
import org.databasebrowser.core.application.schema.SchemaService;
import org.databasebrowser.core.application.session.SessionRegistry;
import org.databasebrowser.core.domain.change.ApplyStatus;
import org.databasebrowser.core.domain.change.request.CreateIndex;
import org.databasebrowser.core.domain.change.request.CreateTable;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.databasebrowser.core.domain.error.Problem;
import org.databasebrowser.core.domain.id.ObjectId;
import org.databasebrowser.core.domain.id.SessionId;
import org.databasebrowser.core.domain.schema.Definition;
import org.databasebrowser.core.domain.schema.Direction;
import org.databasebrowser.core.domain.schema.Index;
import org.databasebrowser.core.domain.schema.IndexTerm;
import org.databasebrowser.core.domain.schema.QualifiedName;
import org.databasebrowser.core.domain.schema.SchemaSnapshot;
import org.databasebrowser.core.domain.schema.Table;
import org.databasebrowser.core.domain.schema.constraint.Unique;
import org.junit.jupiter.api.Test;

class SchemaRegressionTest {
    @Test
    void schemaServiceUsesRegistryAndConsumesPlanOnce() {
        var adapter = new CoreUseCasesTest.Fake();
        try (var sessions = new SessionRegistry(List.of(adapter))) {
            var schema = new SchemaService.Factory(sessions, (target, text, options) -> {});
            SessionId first = sessions.connect(
                CoreUseCasesTest.settings("first")).id();
            SessionId second = sessions.connect(
                CoreUseCasesTest.settings("second")).id();
            var firstSchema = schema.forSession(first);
            var secondSchema = schema.forSession(second);
            assertEquals(1, firstSchema.supportedTypes().size());

            var preview = firstSchema.prepareChange(
                new CreateTable(CoreUseCasesTest.table(first, "draft")));
            var planId = preview.plan().orElseThrow().id();
            CoreUseCasesTest.code(ErrorCode.WRONG_SESSION, () -> secondSchema.applyChange(planId));
            assertEquals(ApplyStatus.APPLIED, firstSchema.applyChange(planId).status());
            CoreUseCasesTest.code(ErrorCode.ALREADY_APPLIED, () -> firstSchema.applyChange(planId));

            sessions.disconnect(first);
            CoreUseCasesTest.code(ErrorCode.UNKNOWN_SESSION, firstSchema::readSchema);
            assertEquals(second, secondSchema.readSchema().session());
        }
    }

    @Test
    void duplicateConstraintPathUsesOriginalRowIndex() {
        Table draft = CoreUseCasesTest.table(new SessionId(java.util.UUID.randomUUID()), "draft");
        Table table = new Table(draft.id(), draft.name(), draft.columns(),
            List.of(new Unique(Optional.empty(), List.of("id")),
                new Unique(Optional.of("same"), List.of("id")),
                new Unique(Optional.of("SAME"), List.of("id"))),
            draft.definition());

        List<Problem> problems =
            new ChangeValidator(String::equalsIgnoreCase).validate(new CreateTable(table));

        assertEquals(1, problems.size());
        assertEquals("duplicate", problems.get(0).code());
        assertEquals("table.constraints[2]", problems.get(0).path());
    }

    @Test
    void delegatesIndexCreationOnTableWithReadOnlyDefinition() {
        CoreUseCasesTest.Fake adapter = new CoreUseCasesTest.Fake() {
            @Override
            public SchemaSnapshot readSchema(SessionId session) {
                Table table = CoreUseCasesTest.table(session, "existing");
                Definition definition = new Definition(Optional.of("source"), Map.of(), false);
                Table readOnly = new Table(table.id(), table.name(), table.columns(),
                    table.constraints(), definition);
                return new SchemaSnapshot(session, id(), tokens.get(session), List.of(), List.of(readOnly),
                    CoreUseCasesTest.DEPS);
            }
        };
        try (var sessions = new SessionRegistry(List.of(adapter))) {
            var schema = new SchemaService.Factory(sessions, (target, text, options) -> {});
            SessionId session = sessions.connect(
                CoreUseCasesTest.settings("db")).id();
            var index = new Index(new ObjectId(session, "new-index"),
                new QualifiedName(Optional.empty(), Optional.empty(), "new_index"),
                new ObjectId(session, "existing"), false,
                List.of(new IndexTerm(Optional.of("id"), Optional.empty(), Direction.ASC,
                    Optional.empty())), Optional.empty(), CoreUseCasesTest.DEFINITION);
            var prepared = schema.forSession(session).prepareChange(new CreateIndex(index));
            assertTrue(prepared.plan().isPresent());
            assertEquals(1, adapter.prepares);
        }
    }
}
