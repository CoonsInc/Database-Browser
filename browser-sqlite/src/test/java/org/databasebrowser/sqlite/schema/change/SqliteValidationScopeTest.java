package org.databasebrowser.sqlite.schema.change;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;

import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.SchemaChangeDraft;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.error.SqlExecutionException;
import org.databasebrowser.core.domain.columns.DefaultValue;
import org.databasebrowser.core.domain.columns.GeneratedValue;
import org.databasebrowser.sqlite.domain.columns.SqliteGeneratedMode;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaCatalog;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaReader;
import org.junit.jupiter.api.Test;
import org.sqlite.Collation;
import org.sqlite.SQLiteConnection;

class SqliteValidationScopeTest {
    private static void accepted(SchemaChangeDraft draft) {
        assertFalse(draft.blocked(), draft.errors()::toString);
    }

    @Test
    void unrelatedConnectionLocalCollationDoesNotPreventPreviews() throws SQLException {
        try (var db = (SQLiteConnection) DriverManager.getConnection("jdbc:sqlite::memory:");
             var statement = db.createStatement()) {
            // Воспроизведение всей схемы на другом подключении упадёт на этом индексе.
            Collation.create(db, "local_order", new Collation() {
                @Override
                protected int xCompare(String a, String b) {
                    return a.compareTo(b);
                }
            });
            statement.execute("PRAGMA foreign_keys=ON");
            statement.execute("CREATE TABLE unrelated(a)");
            statement.execute("CREATE INDEX local_idx ON unrelated(a COLLATE local_order)");
            statement.execute("CREATE TABLE t(a,b)");
            statement.execute("INSERT INTO t VALUES(1,2)");
            statement.execute("CREATE INDEX ix ON t(a)");
            statement.execute("CREATE UNIQUE INDEX ux ON t(b)");
            statement.execute("CREATE TABLE parent(id INTEGER PRIMARY KEY, code TEXT)");
            statement.execute("CREATE UNIQUE INDEX other_key ON parent(code COLLATE local_order)");
            statement.execute("CREATE TABLE ref(id REFERENCES parent(id))");
            statement.execute("CREATE TABLE child(x REFERENCES t(b))");

            var catalog = new SqliteSchemaCatalog(db);
            var snapshot = new SqliteSchemaReader(db, catalog).read();
            var changes = new SqliteSchemaChange(db, catalog).forSnapshot(snapshot);
            var version = catalog.databaseVersion();
            var plain = new Column("c", () -> "INTEGER", true, null);
            var generated = new Column("g", () -> "INTEGER", true, new GeneratedValue("c+1", SqliteGeneratedMode.VIRTUAL));
            accepted(changes.prepareCreateTable("main", new Table("simple", List.of(plain), List.of(), List.of(), List.of(), null)));
            accepted(changes.prepareCreateTable("main", new Table("computed", List.of(plain, generated), List.of(), List.of(), List.of(), null)));
            accepted(changes.prepareAddColumn("main", "t", plain));
            accepted(changes.prepareAddColumn("main", "t", new Column("c", () -> "INT", false, new DefaultValue("1"))));
            accepted(changes.prepareAddColumn("main", "t", new Column("g", () -> "INT", true,
                new GeneratedValue("a+b", SqliteGeneratedMode.VIRTUAL))));
            accepted(changes.prepareCreateView("main", new View("v", "SELECT a FROM t", List.of(), List.of(), null)));
            accepted(changes.prepareDropIndex("main", "ix"));
            accepted(changes.prepareDropIndex("main", "other_key"));
            accepted(changes.prepareRenameColumn("main", "t", "a", "new_a"));
            accepted(changes.prepareDropTable("main", "child"));
            var columnDrop = changes.prepareDropColumn("main", "t", "a");
            assertTrue(columnDrop.blocked());
            assertTrue(columnDrop.errors().getFirst().contains("ix"), columnDrop.errors()::toString);
            var drop = changes.prepareDropIndex("main", "ux");
            accepted(drop);
            var error = assertThrows(SqlExecutionException.class, () -> changes.apply(drop));
            assertTrue(error.getMessage().contains("child"), error::getMessage);
            assertNotNull(error.vendorCode());
            assertEquals(version, catalog.databaseVersion());
        }
    }
}
