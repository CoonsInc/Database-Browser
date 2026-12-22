package org.databasebrowser.sqlite;

import static org.databasebrowser.sqlite.domain.constraints.SqliteConstraintKind.*;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.databasebrowser.core.application.DatabaseServices;
import org.databasebrowser.core.application.services.ConnectionService;
import org.databasebrowser.core.application.services.SchemaService;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.SchemaChangeDraft;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.columns.DefaultValue;
import org.databasebrowser.core.domain.columns.GeneratedValue;
import org.databasebrowser.core.domain.connections.ConnectionValue;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.sqlite.domain.columns.SqliteGeneratedMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TableRebuildTest {
    private final ConnectionService browser = new ConnectionService(Map.of("sqlite", new SqliteAdapterFactory()), (p, s) -> {});
    private final DatabaseServices session = browser.open("sqlite", "test",
        List.of(new ConnectionValue("location", ":memory:")));
    private final SchemaService schema = session.schema();

    @AfterEach
    void close() {
        browser.close();
    }

    private void sql(String command) {
        try (var cursor = session.sql().execute(command, Duration.ofSeconds(5))) {
            assertTrue(cursor.columns().isEmpty());
        }
    }

    private Object scalar(String command) {
        try (var cursor = session.sql().execute(command, Duration.ofSeconds(5))) {
            return cursor.fetch(1).rows().getFirst().valueAt(0);
        }
    }

    private void apply(SchemaChangeDraft draft) {
        assertFalse(draft.blocked(), draft.errors()::toString);
        schema.applyChange(draft);
        restored();
    }

    private void restored() {
        assertEquals("1", scalar("PRAGMA foreign_keys").toString());
        assertEquals("0", scalar("PRAGMA legacy_alter_table").toString());
        assertEquals("0", scalar("SELECT count(*) FROM sqlite_schema WHERE name GLOB 'dbbrowser_*'").toString());
    }

    private Table table(String name) {
        return schema.readSchema().schemas().getFirst().tables().stream()
            .filter(t -> t.name().equals(name)).findFirst().orElseThrow();
    }

    private void drop(String table, String name) {
        var t = table(table);
        var selected = t.constraints().stream().filter(c -> name.equals(c.name())).findFirst().orElseThrow();
        apply(schema.prepareDropConstraint("main", t, t.constraints().indexOf(selected)));
    }

    private Constraint unique(String column) {
        return new Constraint("uq", UNIQUE.withColumns(List.of(column)));
    }

    @Test
    void addsAndDropsAllTableConstraints() {
        sql("CREATE TABLE p(a,b,PRIMARY KEY(a,b))");
        sql("INSERT INTO p VALUES(1,2)");
        sql("CREATE TABLE t(a INT,b INT)");
        sql("INSERT INTO t(rowid,a,b) VALUES(40,1,2)");
        var fields = List.of("a", "b");
        for (var c : List.of(new Constraint("pk", PRIMARY_KEY.withColumns(fields)), unique("b"),
            new Constraint("positive", CHECK.withExpression("a > 0")),
            new Constraint("link", FOREIGN_KEY.withReference("p", fields, List.of())))) {
            apply(schema.prepareAddConstraint("main", "t", c));
        }
        assertEquals(4, table("t").constraints().size());
        assertThrows(CoreException.class, () -> sql("INSERT INTO t VALUES(2,3)"));
        for (var name : List.of("link","positive","uq","pk")) drop("t", name);
        assertTrue(table("t").constraints().isEmpty());
        assertEquals("40", scalar("SELECT rowid FROM t").toString());
        sql("INSERT INTO t VALUES(1,2)");
    }

    @Test
    void preservesCascadeChildrenViewsTriggersSequenceAndPartialIndex() {
        sql("CREATE TABLE p(id INTEGER PRIMARY KEY AUTOINCREMENT, code TEXT COLLATE NOCASE, n INT AS (length(code)) STORED) STRICT");
        sql("CREATE UNIQUE INDEX ix ON p(lower(code)) WHERE code IS NOT NULL");
        sql("INSERT INTO p VALUES (1,'a'),(75,'z')");
        sql("DELETE FROM p WHERE id=75");
        sql("CREATE TABLE child(ref REFERENCES p(id) ON DELETE CASCADE)");
        sql("INSERT INTO child VALUES(1)");
        sql("CREATE VIEW v AS SELECT code,n FROM p");
        sql("CREATE TABLE log(x)");
        sql("CREATE TRIGGER tr AFTER INSERT ON p BEGIN INSERT INTO log VALUES(new.id); END");
        sql("CREATE TRIGGER outside AFTER INSERT ON log BEGIN SELECT code FROM p; END");
        apply(schema.prepareAlterColumn("main","p","code", new Column("code", () -> "TEXT", false, new DefaultValue("'abc'"))));
        assertEquals("1", scalar("SELECT count(*) FROM child").toString());
        assertEquals("0", scalar("SELECT count(*) FROM log").toString());
        assertEquals("1", scalar("SELECT n FROM v WHERE code='A'").toString());
        assertThrows(CoreException.class, () -> sql("INSERT INTO p(code) VALUES('A')"));
        sql("INSERT INTO p DEFAULT VALUES");
        assertEquals("76", scalar("SELECT x FROM log").toString());
        assertEquals("1", scalar("SELECT strict FROM pragma_table_list WHERE name='p'").toString());
        assertTrue(table("p").sourceSql().contains("STORED"));
    }

    @Test
    void blocksBadDataBeforeCopy() {
        sql("CREATE TABLE p(id INTEGER PRIMARY KEY)");
        sql("CREATE TABLE t(a,b)");
        sql("INSERT INTO t VALUES(1,NULL),(1,3)");
        var before = schema.exportDdl();
        for (var c : List.of(unique("a"), new Constraint("pk", PRIMARY_KEY.withColumns(List.of("a","b"))),
            new Constraint("check_a", CHECK.withExpression("a > 1")),
            new Constraint("fk", FOREIGN_KEY.withReference("p", List.of("a"), List.of())))) {
            var draft = schema.prepareAddConstraint("main", "t", c);
            assertTrue(draft.blocked(), draft::ddl);
            assertThrows(CoreException.class, () -> schema.applyChange(draft));
        }
        assertTrue(schema.prepareAlterColumn("main","t","b", new Column("b", () -> "", false, null)).blocked());
        assertEquals(before, schema.exportDdl());
        assertEquals("2", scalar("SELECT count(*) FROM t").toString());
    }

    @Test
    void removesInlineConstraintsWithoutLosingNeighbors() {
        sql("CREATE TABLE p(id INTEGER PRIMARY KEY)");
        sql("CREATE TABLE t(a TEXT CONSTRAINT uq UNIQUE ON CONFLICT IGNORE NOT NULL DEFAULT 'a,b', "
            + "b INT CONSTRAINT link REFERENCES p(id) ON DELETE SET NULL DEFERRABLE INITIALLY DEFERRED "
            + "CONSTRAINT valid CHECK(coalesce(b,0)>=0))");
        drop("t","uq");
        drop("t","link");
        assertTrue(table("t").sourceSql().contains("NOT NULL DEFAULT 'a,b'"));
        assertThrows(CoreException.class, () -> sql("INSERT INTO t(b) VALUES(-1)"));
        drop("t","valid");
        sql("INSERT INTO t(b) VALUES(-1),(-1)");
        assertEquals("a,b", scalar("SELECT a FROM t").toString());
    }

    @Test
    void protectedKeysAndWithoutRowid() {
        sql("CREATE TABLE t(a TEXT PRIMARY KEY, b INT) WITHOUT ROWID, STRICT");
        sql("INSERT INTO t VALUES('abc',2)");
        assertTrue(schema.prepareDropConstraint("main", table("t"), 0).blocked());
        apply(schema.prepareAddConstraint("main","t",unique("b")));
        assertEquals("1", scalar("SELECT wr FROM pragma_table_list WHERE name='t'").toString());
        sql("CREATE TABLE p(id INTEGER PRIMARY KEY, col)");
        assertTrue(schema.prepareDropConstraint("main", table("p"), 0).blocked());
    }

    @Test
    void rollbackOnLossyConversionAndFailedIndexRecreation() {
        sql("CREATE TABLE t(a TEXT, b INT)");
        sql("INSERT INTO t VALUES('001',1),('2',2)");
        sql("CREATE UNIQUE INDEX ix ON t(b)");
        var original = schema.exportDdl();
        var type = schema.prepareAlterColumn("main","t","a",new Column("a", () -> "INTEGER", true, null));
        assertFalse(type.blocked());
        assertThrows(CoreException.class, () -> schema.applyChange(type));
        restored();
        assertEquals("001", scalar("SELECT a FROM t WHERE b=1"));
        var generated = new Column("b", () -> "INT", true, new GeneratedValue("length(a)-length(a)", SqliteGeneratedMode.VIRTUAL));
        var index = schema.prepareAlterColumn("main","t","b",generated);
        assertFalse(index.blocked());
        assertThrows(CoreException.class, () -> schema.applyChange(index));
        restored();
        schema.refreshSchema();
        assertEquals(original, schema.exportDdl());
        assertEquals("3", scalar("SELECT sum(b) FROM t").toString());
        sql("UPDATE t SET a='1' WHERE b=1");
        apply(schema.prepareAlterColumn("main","t","a",new Column("a", () -> "INTEGER", true, null)));
        assertEquals("integer", scalar("SELECT typeof(a) FROM t"));
    }

    @Test
    void generatedColumnsAndAttachedSchema() {
        sql("ATTACH ':memory:' AS aux");
        sql("CREATE TABLE aux.t(a INT,b AS (a*2))");
        sql("CREATE INDEX aux.ix ON t(b)");
        sql("INSERT INTO aux.t(a) VALUES(3)");
        apply(schema.prepareAlterColumn("aux","t","b", new Column("b", () -> "INTEGER", false,
            new GeneratedValue("a*3", SqliteGeneratedMode.STORED))));
        assertEquals("9", scalar("SELECT b FROM aux.t").toString());
        apply(schema.prepareAlterColumn("aux","t","b", new Column("b", () -> "INTEGER", true, null)));
        sql("UPDATE aux.t SET a=5");
        assertEquals("9", scalar("SELECT b FROM aux.t INDEXED BY ix").toString());
    }

    @Test
    void selfReferencesAndTempTriggersRemainBoundToOriginalTable() {
        sql("CREATE TABLE t(id INTEGER PRIMARY KEY,parent INT REFERENCES t(id) ON DELETE CASCADE, name TEXT)");
        sql("INSERT INTO t VALUES(1,NULL,'a'),(2,1,'b')");
        sql("CREATE TEMP TABLE log(x)");
        sql("CREATE TEMP TRIGGER tr AFTER INSERT ON main.t BEGIN INSERT INTO log VALUES(new.id); END");
        apply(schema.prepareAddConstraint("main", "t", unique("name")));
        assertEquals("t", scalar("SELECT [table] FROM pragma_foreign_key_list('t')"));
        assertEquals("0", scalar("SELECT count(*) FROM log").toString());
        sql("INSERT INTO t VALUES(3,2,'c')");
        assertEquals("3", scalar("SELECT x FROM log").toString());
        sql("DELETE FROM t WHERE id=1");
        assertEquals("0", scalar("SELECT count(*) FROM t").toString());
    }

    @Test
    void rollbackOnBrokenIncomingReferenceAfterChangingGeneratedKey() {
        sql("CREATE TABLE p(x, code INT GENERATED ALWAYS AS (x+1) UNIQUE)");
        sql("INSERT INTO p(x) VALUES(3)");
        sql("CREATE TABLE c(ref REFERENCES p(code) ON DELETE CASCADE)");
        sql("INSERT INTO c VALUES(4)");
        var change = schema.prepareAlterColumn("main", "p", "code", new Column("code", () -> "INT", true,
            new GeneratedValue("x+2", SqliteGeneratedMode.VIRTUAL)));
        assertFalse(change.blocked(), change.errors()::toString);
        var failure = assertThrows(CoreException.class, () -> schema.applyChange(change));
        assertTrue(failure.getMessage().contains("внешний ключ таблицы c"), failure::getMessage);
        restored();
        assertEquals("4", scalar("SELECT code FROM p").toString());
        assertEquals("4", scalar("SELECT ref FROM c").toString());
    }

    @Test
    void stalePreviewAndFailedNotNullRestoreSettings() {
        sql("CREATE TABLE t(a INT,b INT)");
        sql("INSERT INTO t VALUES(1,2)");
        var draft = schema.prepareAddConstraint("main", "t", unique("a"));
        sql("INSERT INTO t VALUES(1,3)");
        assertThrows(ConflictException.class, () -> schema.applyChange(draft));
        restored();
        var generated = new Column("b", () -> "INT", false, new GeneratedValue("NULL", SqliteGeneratedMode.VIRTUAL));
        var invalid = schema.prepareAlterColumn("main", "t", "b", generated);
        assertFalse(invalid.blocked());
        assertThrows(CoreException.class, () -> schema.applyChange(invalid));
        restored();
        assertEquals("5", scalar("SELECT sum(b) FROM t").toString());
    }

    @Test
    void quotedIdentifiersAndAnonymousChecks() {
        sql("CREATE TABLE [a.b]([key field] INT, [val] TEXT DEFAULT ('a,b') CHECK(length(val)>0))");
        sql("INSERT INTO [a.b]([key field]) VALUES(17)");
        apply(schema.prepareDropConstraint("main", table("a.b"), 0));
        apply(schema.prepareAddConstraint("main", "a.b", new Constraint("a b", PRIMARY_KEY.withColumns(List.of("key field")))));
        assertEquals("a,b", scalar("SELECT val FROM [a.b]"));
        assertEquals("a b", table("a.b").constraints().getFirst().name());
        sql("UPDATE [a.b] SET val=''");
        drop("a.b","a b");
    }

    @Test
    void preservesEmptySequenceAndChangesNullabilityBothWays() {
        sql("CREATE TABLE t(id INTEGER PRIMARY KEY AUTOINCREMENT, code TEXT)");
        sql("INSERT INTO t VALUES(105,'ok')");
        sql("DELETE FROM t");
        apply(schema.prepareAlterColumn("main","t","code",new Column("code", () -> "TEXT", false, null)));
        assertThrows(CoreException.class, () -> sql("INSERT INTO t DEFAULT VALUES"));
        apply(schema.prepareAlterColumn("main","t","code",new Column("code", () -> "TEXT", true, null)));
        sql("INSERT INTO t DEFAULT VALUES");
        assertEquals("106", scalar("SELECT id FROM t").toString());
    }

    @Test
    void fileSurvivesReopenWithNewKeyAndOriginalTrigger(@TempDir Path directory) {
        String file = directory.resolve("rebuild.sqlite").toString().replace("'", "''");
        sql("ATTACH '" + file + "' AS archive");
        sql("CREATE TABLE archive.t(id INTEGER, data TEXT)");
        sql("CREATE TABLE archive.audit(x)");
        sql("INSERT INTO archive.t VALUES(91,'old')");
        sql("CREATE TRIGGER archive.tr AFTER INSERT ON t BEGIN INSERT INTO audit VALUES(new.id); END");
        var pk = new Constraint("pk", PRIMARY_KEY.withColumns(List.of("id")));
        var draft = schema.prepareAddConstraint("archive", "t", pk);
        assertTrue(draft.warnings().stream().anyMatch(w -> w.contains("rowid")));
        apply(draft);
        sql("DETACH archive");
        sql("ATTACH '" + file + "' AS reopened");
        assertEquals("ok", scalar("PRAGMA reopened.integrity_check"));
        assertEquals("91", scalar("SELECT rowid FROM reopened.t WHERE data='old'").toString());
        assertEquals("0", scalar("SELECT count(*) FROM reopened.audit").toString());
        sql("INSERT INTO reopened.t(data) VALUES('new')");
        assertEquals("92", scalar("SELECT x FROM reopened.audit").toString());
        assertThrows(CoreException.class, () -> sql("INSERT INTO reopened.t VALUES(91,'duplicate')"));
    }

    @Test
    void cannotInvalidateExternalTriggerByMakingColumnGenerated() {
        sql("CREATE TABLE t(a,b)");
        sql("INSERT INTO t VALUES(2,5)");
        sql("CREATE TABLE log(x)");
        sql("CREATE TRIGGER tr AFTER INSERT ON log BEGIN UPDATE t SET b=new.x; END");
        var change = schema.prepareAlterColumn("main", "t", "b", new Column("b", () -> "", true,
            new GeneratedValue("a*3", SqliteGeneratedMode.VIRTUAL)));
        assertFalse(change.blocked(), change.errors()::toString);
        var error = assertThrows(CoreException.class, () -> schema.applyChange(change));
        assertTrue(error.getMessage().contains("триггер tr"), error::getMessage);
        restored();
        sql("INSERT INTO log VALUES(20)");
        assertEquals("20", scalar("SELECT b FROM t").toString());
    }

    @Test
    void refusesReattachedDatabaseEvenWhenVersionCountersMatch() {
        sql("ATTACH ':memory:' AS aux");
        sql("CREATE TABLE aux.t(a TEXT)");
        var old = schema.prepareAddConstraint("aux", "t", unique("a"));
        assertFalse(old.blocked());
        sql("DETACH aux");
        sql("ATTACH ':memory:' AS aux");
        sql("CREATE TABLE aux.t AS SELECT 'one' AS a, 42 AS extra");
        assertThrows(ConflictException.class, () -> schema.applyChange(old));
        assertEquals("42", scalar("SELECT extra FROM aux.t").toString());
        apply(schema.prepareAddConstraint("aux", "t", unique("a")));
        assertEquals("42", scalar("SELECT extra FROM aux.t").toString());
    }

    @Test
    void cannotTransferPreviewToAnotherSession() {
        sql("CREATE TABLE t(a TEXT)");
        var draft = schema.prepareAddConstraint("main", "t", unique("a"));
        try (var other = new ConnectionService(Map.of("sqlite", new SqliteAdapterFactory()), (p, s) -> {})) {
            var target = other.open("sqlite", "another", List.of(new ConnectionValue("location", ":memory:")));
            try (var cursor = target.sql().execute("CREATE TABLE t(a TEXT)", Duration.ofSeconds(5))) {
                assertTrue(cursor.columns().isEmpty());
            }
            assertThrows(ConflictException.class, () -> target.schema().applyChange(draft));
        }
        apply(draft);
    }
}
