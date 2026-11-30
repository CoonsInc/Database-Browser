package org.databasebrowser.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.databasebrowser.core.application.schema.SchemaService;
import org.databasebrowser.core.application.session.SessionRegistry;
import org.databasebrowser.core.domain.change.request.AddColumn;
import org.databasebrowser.core.domain.change.request.CreateTable;
import org.databasebrowser.core.domain.id.ObjectId;
import org.databasebrowser.core.domain.id.SessionId;
import org.databasebrowser.core.domain.schema.Column;
import org.databasebrowser.core.domain.schema.DataType;
import org.databasebrowser.core.domain.schema.SchemaSnapshot;
import org.databasebrowser.core.domain.schema.Table;
import org.junit.jupiter.api.Test;

class ColumnTypeTest {
    @Test
    void passesAnUndeclaredTypeToTheAdapter() {
        var adapter = new CoreUseCasesTest.Fake();
        try (var sessions = new SessionRegistry(List.of(adapter))) {
            SessionId session = connect(sessions);
            var schema = new SchemaService.Factory(sessions, (target, text, options) -> {}).forSession(session);
            var request = new CreateTable(tableWithType(session, "draft", DataType.undeclared()));

            var preparation = schema.prepareChange(request);

            assertTrue(preparation.problems().isEmpty());
            assertEquals(request, adapter.prepared.preview().request());
            assertFalse(request.table().columns().get(0).type().declared());
        }
    }

    @Test
    void keepsValidatingAnExplicitTypeDeclaration() {
        var adapter = new CoreUseCasesTest.Fake();
        try (var sessions = new SessionRegistry(List.of(adapter))) {
            SessionId session = connect(sessions);
            var schema = new SchemaService.Factory(sessions, (target, text, options) -> {}).forSession(session);
            var blank = new DataType("", List.of(), Optional.empty(), false);
            var request = new CreateTable(tableWithType(session, "draft", blank));

            var preparation = schema.prepareChange(request);

            assertTrue(preparation.plan().isEmpty());
            assertEquals("table.columns[0].type.name", preparation.problems().get(0).path());
            assertEquals(0, adapter.prepares);
        }
    }

    @Test
    void canEditAnExistingTableWithAnUndeclaredColumnType() {
        var adapter = new CoreUseCasesTest.Fake() {
            @Override
            public SchemaSnapshot readSchema(SessionId session) {
                return new SchemaSnapshot(session, id(), tokens.get(session), List.of(),
                    List.of(tableWithType(session, "existing", DataType.undeclared())),
                    CoreUseCasesTest.DEPS);
            }
        };
        try (var sessions = new SessionRegistry(List.of(adapter))) {
            SessionId session = connect(sessions);
            var schema = new SchemaService.Factory(sessions, (target, text, options) -> {}).forSession(session);
            var typed = new DataType("TEXT", List.of(), Optional.empty(), true);
            var addition = new Column("note", typed, true, Optional.empty(), Map.of());

            var preparation = schema.prepareChange(
                new AddColumn(new ObjectId(session, "existing"), addition));

            assertTrue(preparation.plan().isPresent());
            assertEquals(1, adapter.prepares);
        }
    }

    private static SessionId connect(SessionRegistry sessions) {
        return sessions.connect(CoreUseCasesTest.settings("test"))
            .id();
    }

    private static Table tableWithType(SessionId session, String name, DataType type) {
        Table table = CoreUseCasesTest.table(session, name);
        var column = new Column("id", type, false, Optional.empty(), Map.of());
        return new Table(table.id(), table.name(), List.of(column), table.constraints(),
            table.definition());
    }
}
