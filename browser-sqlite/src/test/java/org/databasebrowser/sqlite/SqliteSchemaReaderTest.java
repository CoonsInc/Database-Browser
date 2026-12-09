package org.databasebrowser.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.DataType;
import org.databasebrowser.core.domain.Index;
import org.databasebrowser.core.domain.Trigger;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.constraints.ConstraintKind;
import org.databasebrowser.core.domain.schema.ObjectKind;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteConnection;

class SqliteSchemaReaderTest {
    @TempDir
    Path folder;

    @Test
    void readsSchemaObjectsAndTheirDependencies() throws SQLException {
        var connection = (SQLiteConnection) DriverManager.getConnection("jdbc:sqlite::memory:");
        try (var adapter = new SqliteAdapter(connection, false); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE parent (id INTEGER PRIMARY KEY)");
            statement.execute("CREATE TABLE child (value TEXT UNIQUE, parent_id INTEGER REFERENCES parent(id))");
            statement.execute("CREATE INDEX child_parent ON child(parent_id) WHERE parent_id IS NOT NULL");
            statement.execute("CREATE VIEW items_view AS SELECT * FROM child");
            statement.execute("""
                CREATE TRIGGER child_insert AFTER INSERT ON child
                BEGIN INSERT INTO parent (id) VALUES (NULL); END
                """);

            var snapshot = adapter.schema().read();
            var main = snapshot.schemas().stream().filter(schema -> schema.name().equals("main"))
                .findFirst().orElseThrow();
            var child = main.tables().stream().filter(table -> table.name().equals("child"))
                .findFirst().orElseThrow();

            assertEquals(List.of("value", "parent_id"), child.columns().stream().map(Column::name).toList());
            assertEquals(List.of("FOREIGN KEY", "UNIQUE"),
                child.constraints().stream().map(constraint -> constraint.kind().type()).sorted().toList());
            assertEquals(List.of("child_parent", "sqlite_autoindex_child_1"),
                child.indexes().stream().map(Index::name).toList());
            assertEquals(List.of("items_view"), main.views().stream().map(View::name).toList());
            assertEquals(List.of("child_insert"), child.triggers().stream().map(Trigger::name).toList());
            assertEquals(List.of(new SchemaObjectRef("main", ObjectKind.TABLE, "child")),
                snapshot.sqlReferences().get(new SchemaObjectRef("main", ObjectKind.VIEW, "items_view")));
            assertEquals(List.of(new SchemaObjectRef("main", ObjectKind.TABLE, "parent")),
                snapshot.sqlReferences().get(new SchemaObjectRef("main", ObjectKind.TRIGGER, "child_insert")));

            var vocabulary = adapter.vocabulary();
            assertEquals(List.of("INTEGER", "INT", "REAL", "TEXT", "BLOB", "NUMERIC", "ANY"),
                vocabulary.availableDataType().stream().map(DataType::name).toList());
            assertEquals(List.of("PRIMARY KEY", "UNIQUE", "CHECK", "FOREIGN KEY"),
                vocabulary.availableConstraintKind().stream().map(ConstraintKind::type).toList());
        }
    }

    @Test
    void distinguishesSchemaAndDataChangesAcrossConnections() throws SQLException {
        var url = "jdbc:sqlite:" + folder.resolve("versions.sqlite");
        var connection = (SQLiteConnection) DriverManager.getConnection(url);
        try (var adapter = new SqliteAdapter(connection, false);
             var local = connection.createStatement();
             var other = DriverManager.getConnection(url);
             var external = other.createStatement()) {
            var reader = adapter.schema();
            var initialSchema = reader.getSchemaVersion();
            var initialData = reader.getDatabaseVersion();
            external.execute("CREATE TABLE items (id INTEGER)");

            var schemaAfterDdl = reader.getSchemaVersion();
            var dataAfterDdl = reader.getDatabaseVersion();
            assertNotEquals(initialSchema, schemaAfterDdl);
            assertNotEquals(initialData, dataAfterDdl);

            local.execute("INSERT INTO items VALUES (1)");
            var dataAfterLocalWrite = reader.getDatabaseVersion();
            assertEquals(schemaAfterDdl, reader.getSchemaVersion());
            assertNotEquals(dataAfterDdl, dataAfterLocalWrite);

            external.execute("INSERT INTO items VALUES (2)");
            assertEquals(schemaAfterDdl, reader.getSchemaVersion());
            assertNotEquals(dataAfterLocalWrite, reader.getDatabaseVersion());
        }
    }
}
