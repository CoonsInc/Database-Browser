package org.databasebrowser.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.databasebrowser.core.application.DatabaseServices;
import org.databasebrowser.core.application.services.ConnectionService;
import org.databasebrowser.core.application.services.SchemaService;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.DataType;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.columns.GeneratedMode;
import org.databasebrowser.core.domain.connections.ConnectionValue;
import org.databasebrowser.core.domain.constraints.ColumnConstraintKind;
import org.databasebrowser.core.domain.constraints.ColumnsDetail;
import org.databasebrowser.core.domain.constraints.ConstraintKind;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.triggers.TriggerEventKind;
import org.databasebrowser.core.domain.triggers.TriggerTiming;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CreateTablePreviewTest {

    @TempDir
    Path folder;

    @Test
    void exposesSqliteVocabularyThroughTheConnection() {
        try (var browser = browser();
             var connection = browser.open("sqlite", "Память", List.of(new ConnectionValue("location", ":memory:")))) {
            var vocabulary = connection.vocabulary();

            assertEquals(List.of("INTEGER", "INT", "REAL", "TEXT", "BLOB", "NUMERIC", "ANY"),
                vocabulary.availableTypes().stream().map(DataType::name).toList());
            assertEquals(List.of("PRIMARY KEY", "UNIQUE", "CHECK", "FOREIGN KEY"),
                vocabulary.availableConstraintKinds().stream().map(ConstraintKind::type).toList());
            assertEquals(List.of("VIRTUAL", "STORED"),
                vocabulary.availableGeneratedModes().stream().map(GeneratedMode::type).toList());
            assertEquals(List.of("INSERT", "UPDATE", "DELETE"),
                vocabulary.availableTriggerEventKinds().stream().map(TriggerEventKind::type).toList());
            assertEquals(List.of("BEFORE", "AFTER", "INSTEAD OF"),
                vocabulary.availableTriggerTimings().stream().map(TriggerTiming::type).toList());
        }
    }

    @Test
    void consumesOnlyTheDisplayedPlanAndRetainsCompositePrimaryKey() {
        try (var browser = browser();
             var connection = browser.open("sqlite", "Память", List.of(new ConnectionValue("location", ":memory:")))) {
            var schema = connection.schema();
            var plan = schema.prepareCreateTable(table(connection, "order; \"items\""));

            assertFalse(plan.blocked());
            assertTrue(plan.ddl().contains("\"order; \"\"items\"\"\""));
            assertTrue(schema.readSchema().schemas().get(0).tables().isEmpty());

            schema.applyChange(plan);

            assertThrows(ConflictException.class, () -> schema.applyChange(plan));

            var saved = schema.readSchema().schemas().get(0).tables().get(0);

            assertEquals("order; \"items\"", saved.name());

            var primaryKey = (ColumnsDetail) saved.constraints().getFirst().kind().detail();

            assertEquals(List.of("left", "right"), primaryKey.columns());
        }
    }

    @Test
    void rejectsStaleAndInvalidPreviewsWithoutCreatingTheirTables() {
        var file = new ConnectionValue("location", folder.resolve("changes.sqlite").toString());

        try (var browser = browser();
             var owner = browser.open("sqlite", "Исходное", List.of(file));
             var external = browser();
             var other = external.open("sqlite", "Параллельное", List.of(file))) {
            var schema = owner.schema();
            execute(owner, "CREATE TABLE existing (x)");

            var plan = schema.prepareCreateTable(table(owner, "new_items"));
            execute(other, "INSERT INTO existing VALUES (1)");

            assertThrows(ConflictException.class, () -> schema.applyChange(plan));
            assertEquals(List.of("existing"), names(schema));

            var beforeExternalDdl = schema.readSchema();
            var staleSchema = schema.prepareCreateTable(table(owner, "new_items"));
            execute(other, "CREATE TABLE introduced (id)");

            assertThrows(ConflictException.class,
                () -> schema.applyChange(staleSchema));
            assertNotSame(beforeExternalDdl, schema.readSchema());
            assertEquals(List.of("existing", "introduced"), names(schema));

            var staleLocal = schema.prepareCreateTable(table(owner, "new_items"));
            execute(owner, "INSERT INTO existing VALUES (2)");

            assertThrows(ConflictException.class,
                () -> schema.applyChange(staleLocal));

            var invalid = assertThrows(InvalidInputException.class,
                () -> schema.prepareCreateTable(table(owner, " ")));
            assertTrue(invalid.getMessage().contains("имя объекта схемы"));
            assertEquals(List.of("existing", "introduced"), names(schema));

            schema.applyChange(schema.prepareCreateTable(table(owner, "new_items")));

            assertEquals(List.of("existing", "introduced", "new_items"), names(schema));
        }
    }

    private static void execute(DatabaseServices session, String sql) {
        var service = session.sql();

        try (var cursor = service.execute(sql, Duration.ofSeconds(30))) {
            assertTrue(cursor.columns().isEmpty());
        }
    }

    private static ConnectionService browser() {
        return new ConnectionService(Map.of("sqlite", new SqliteAdapterFactory()), (path, text) -> {});
    }

    private static Table table(DatabaseServices connection, String name) {
        var vocabulary = connection.vocabulary();
        var type = vocabulary.availableTypes().get(0);
        var columns = List.of(new Column("left", type, false, null), new Column("right", type, false, null));
        var primary = (ColumnConstraintKind) vocabulary.availableConstraintKinds().get(0);
        var key = new Constraint(null, primary.withColumns(List.of("left", "right")));

        return new Table(name, columns, List.of(key), List.of(), List.of(), null);
    }

    private static List<String> names(SchemaService schema) {
        return schema.readSchema().schemas().get(0).tables().stream().map(Table::name).toList();
    }
}
