package org.databasebrowser.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.databasebrowser.core.application.session.BrowserSessions;
import org.databasebrowser.core.application.schema.SchemaService;
import org.databasebrowser.core.application.sql.SqlOptions;
import org.databasebrowser.core.application.session.SessionUseCases;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.connections.ConnectionValue;
import org.databasebrowser.core.domain.constraints.ColumnsDetail;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CreateTablePreviewTest {
    @TempDir
    Path folder;

    @Test
    void consumesOnlyTheDisplayedPlanAndRetainsCompositePrimaryKey() {
        try (var browser = browser();
             var connection = browser.open("sqlite", "Память", List.of(new ConnectionValue("location", ":memory:")))) {
            var schema = connection.schema();
            var plan = schema.prepareCreateTable(table(schema, "order; \"items\""));
            assertFalse(plan.preview().blocked());
            assertTrue(plan.preview().operations().get(0).sql().contains("\"order; \"\"items\"\"\""));
            assertTrue(schema.readSchema().schemas().get(0).tables().isEmpty());

            assertEquals(ErrorCode.NOT_FOUND, assertThrows(CoreException.class,
                () -> schema.applyChange(UUID.randomUUID())).code());

            schema.applyChange(plan.planId().orElseThrow());
            assertEquals(ErrorCode.ALREADY_APPLIED, assertThrows(CoreException.class,
                () -> schema.applyChange(plan.planId().orElseThrow())).code());
            var saved = schema.readSchema().schemas().get(0).tables().get(0);
            assertEquals("order; \"items\"", saved.name());
            assertEquals(List.of("left", "right"), ((ColumnsDetail) saved.constraints().get(0).detail()).columns());
        }
    }

    @Test
    void rejectsStaleAndInvalidPreviewsWithoutCreatingTheirTables() {
        var file = new ConnectionValue("location", folder.resolve("changes.sqlite").toString());
        try (var browser = browser();
             var owner = browser.open("sqlite", "Исходное", List.of(file));
             var other = browser.open("sqlite", "Параллельное", List.of(file))) {
            var schema = owner.schema();
            execute(owner, "CREATE TABLE existing (x)");
            var plan = schema.prepareCreateTable(table(schema, "new_items"));
            execute(other, "INSERT INTO existing VALUES (1)");
            assertEquals(ErrorCode.CONFLICT, assertThrows(CoreException.class, () -> schema.applyChange(plan.planId().orElseThrow())).code());
            assertEquals(List.of("existing"), names(schema));

            var staleSchema = schema.prepareCreateTable(table(schema, "new_items"));
            execute(other, "CREATE TABLE introduced (id)");
            assertEquals(ErrorCode.CONFLICT, assertThrows(CoreException.class, () -> schema.applyChange(staleSchema.planId().orElseThrow())).code());

            var staleLocal = schema.prepareCreateTable(table(schema, "new_items"));
            execute(owner, "INSERT INTO existing VALUES (2)");
            assertEquals(ErrorCode.CONFLICT, assertThrows(CoreException.class, () -> schema.applyChange(staleLocal.planId().orElseThrow())).code());

            var invalid = schema.prepareCreateTable(table(schema, " "));
            assertTrue(invalid.planId().isEmpty());
            assertTrue(invalid.problems().stream().anyMatch(problem -> problem.path().equals("table.name")));
            assertEquals(List.of("existing", "introduced"), names(schema));

            schema.applyChange(schema.prepareCreateTable(table(schema, "new_items")).planId().orElseThrow());
            assertEquals(List.of("existing", "introduced", "new_items"), names(schema));
        }
    }

    private static void execute(SessionUseCases session, String sql) {
        var service = session.sql();
        service.execute(service.newOperationId(), sql, SqlOptions.defaults(1), () -> false);
    }

    private static BrowserSessions browser() {
        return new BrowserSessions(Map.of("sqlite", new SqliteAdapterFactory()), (path, text) -> {});
    }

    private static Table table(SchemaService schema, String name) {
        var type = schema.availableTypes().get(0);
        var columns = List.of(new Column("left", type, false, null), new Column("right", type, false, null));
        var key = new Constraint(null, schema.primaryKeyKind().orElseThrow(),
            (ColumnsDetail) () -> List.of("left", "right"));
        return new Table(name, columns, List.of(key), List.of(), List.of(), null);
    }

    private static List<String> names(SchemaService schema) {
        return schema.readSchema().schemas().get(0).tables().stream().map(Table::name).toList();
    }
}
