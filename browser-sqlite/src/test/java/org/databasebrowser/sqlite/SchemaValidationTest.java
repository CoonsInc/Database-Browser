package org.databasebrowser.sqlite;

import static org.databasebrowser.sqlite.domain.constraints.SqliteConstraintKind.*;
import static org.junit.jupiter.api.Assertions.*;

import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.databasebrowser.core.application.DatabaseServices;
import org.databasebrowser.core.application.services.ConnectionService;
import org.databasebrowser.core.application.services.SchemaService;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.Index;
import org.databasebrowser.core.domain.SchemaChangeDraft;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.columns.DefaultValue;
import org.databasebrowser.core.domain.columns.GeneratedValue;
import org.databasebrowser.core.domain.connections.ConnectionValue;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.sqlite.domain.columns.SqliteGeneratedMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SchemaValidationTest {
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

    private void reject(Supplier<SchemaChangeDraft> action, String reason) {
        String before = schema.exportDdl();
        Object changes = scalar("SELECT total_changes()");
        String message;
        try {
            var draft = action.get();
            assertTrue(draft.blocked(), draft::ddl);
            assertThrows(CoreException.class, () -> schema.applyChange(draft));
            message = draft.errors().getFirst();
        } catch (CoreException e) {
            message = e.getMessage();
        }
        assertTrue(message.contains(reason), message);
        schema.refreshSchema();
        assertEquals(before, schema.exportDdl());
        assertEquals(changes, scalar("SELECT total_changes()"));
    }

    private void rollback(SchemaChangeDraft draft, String reason) {
        assertFalse(draft.blocked(), draft.errors()::toString);
        String before = schema.exportDdl();
        var error = assertThrows(CoreException.class, () -> schema.applyChange(draft), draft::ddl);
        assertTrue(error.getMessage().contains(reason), error::getMessage);
        schema.refreshSchema();
        assertEquals(before, schema.exportDdl());
    }

    private void apply(SchemaChangeDraft draft) {
        assertFalse(draft.blocked(), draft.errors()::toString);
        schema.applyChange(draft);
    }

    private static View view(String name, String query, String... names) {
        return new View(name, query, List.of(names), List.of(), null);
    }

    @Test
    void resolvesQuotedDependenciesAndIgnoresCommentsLiteralsAndUnrelatedAliases() {
        sql("CREATE TABLE t(id, x, spare)");
        sql("INSERT INTO t VALUES (1,2,3)");
        sql("CREATE TABLE other(spare)");
        sql("CREATE VIEW v AS SELECT a.[x], b.spare, 'spare' FROM t a JOIN other b ON a.id=b.spare /* spare */");
        rollback(schema.prepareDropColumn("main", "t", "x"), "v");
        reject(() -> schema.prepareDropTable("main", "t"), "представление v");
        var draft = schema.prepareDropColumn("main", "t", "spare");
        assertFalse(draft.warnings().isEmpty());
        apply(draft);
        assertEquals("2", scalar("SELECT x FROM t").toString());
    }

    @Test
    void blocksBothIndexExpressionsPredicatesAndTriggers() {
        sql("CREATE TABLE t(id, x, flag, y)");
        sql("CREATE INDEX expr ON t(lower(x)) WHERE flag=1");
        sql("CREATE TRIGGER watch AFTER UPDATE OF y ON t BEGIN SELECT 1; END");
        sql("CREATE TABLE log(z)");
        sql("CREATE TRIGGER outside AFTER INSERT ON log BEGIN UPDATE t SET id=new.z; END");
        reject(() -> schema.prepareDropColumn("main", "t", "x"), "expr");
        reject(() -> schema.prepareDropColumn("main", "t", "flag"), "expr");
        reject(() -> schema.prepareDropColumn("main", "t", "y"), "watch");
        rollback(schema.prepareDropColumn("main", "t", "id"), "outside");
        reject(() -> schema.prepareDropTable("main", "t"), "outside");
    }

    @Test
    void protectsLegacyUniqueAndEmptyCascadeChild() {
        sql("CREATE TABLE p(id INTEGER PRIMARY KEY, code TEXT COLLATE NOCASE)");
        sql("CREATE UNIQUE INDEX ux ON p(code)");
        sql("CREATE TABLE c(x REFERENCES p(code) ON DELETE CASCADE)");
        reject(() -> schema.prepareDropTable("main", "p"), "таблицы c");
        reject(() -> schema.prepareDropColumn("main", "p", "code"), "таблицы c");
        rollback(schema.prepareDropIndex("main", "ux"), "таблицы c");
        sql("INSERT INTO p(code) VALUES('xyz')");
        sql("INSERT INTO c VALUES('XYZ')");
        sql("CREATE UNIQUE INDEX replacement ON p(code)");
        apply(schema.prepareDropIndex("main", "ux"));
        assertEquals("XYZ", scalar("SELECT x FROM c"));
    }

    @Test
    void validatesExistingDependenciesOnViewsAndQueries() {
        sql("CREATE TABLE t(a,b)");
        sql("CREATE VIEW v AS SELECT a FROM t");
        sql("CREATE VIEW used AS SELECT * FROM v");
        reject(() -> schema.prepareDropView("main", "v"), "used");
        reject(() -> schema.prepareReplaceView("main", view("v", "SELECT b FROM t")), "used");
        reject(() -> schema.prepareCreateView("main", view("bad", "SELECT missing FROM t")), "не найдены");
        reject(() -> schema.prepareCreateView("main", view("bad", "SELECT a,b FROM t", "only")), "число");
        reject(() -> schema.prepareCreateView("main", view("bad", "SELECT a,b FROM t", "x", "X")), "повторяется");
        reject(() -> schema.prepareCreateView("main", view("bad", "SELECT 1; SELECT 2")), "одну");
        reject(() -> schema.prepareCreateView("main", view("T", "SELECT 1")), "занято");
    }

    @Test
    void partialUniqueIndexGroupsOnlyFilteredNonNullExpressionValues() {
        sql("CREATE TABLE t(x,active)");
        sql("INSERT INTO t VALUES ('Ab',1),('aB',0),(NULL,1),(NULL,1)");
        var index = new Index("ux", "substr(x,1,2) COLLATE NOCASE DESC", true, "active=1", null);
        assertFalse(schema.prepareCreateIndex("main", "t", index).blocked());
        sql("UPDATE t SET active=1");
        reject(() -> schema.prepareCreateIndex("main", "t", index), "повторяющиеся");
        reject(() -> schema.prepareCreateIndex("main", "t", new Index("ix", "x", false, "missing", null)), "ix");
    }

    private static Column column(String name) {
        return new Column(name, () -> "", true, null);
    }

    private static Column generated(String name, String expression) {
        return new Column(name, () -> "", true, new GeneratedValue(expression, SqliteGeneratedMode.VIRTUAL));
    }

    private static Table table(List<Column> columns, Constraint... constraints) {
        return new Table("t", columns, List.of(constraints), List.of(), List.of(), null);
    }

    @Test
    void validatesDefaultsComputedColumnsAndCheck() {
        rollback(schema.prepareCreateTable(table(List.of(column("a"), generated("b", "b+1")))), "цикл");
        rollback(schema.prepareCreateTable(table(List.of(column("a"), generated("b", "c"), generated("c", "b")))), "цикл");
        reject(() -> schema.prepareCreateTable(table(List.of(column("a")),
            new Constraint(null, CHECK.withExpression("absent > 1")))), "CHECK");
        sql("CREATE TABLE t(a,b CHECK(a>0), x AS (b+1))");
        sql("INSERT INTO t(a,b) VALUES(1,2)");
        rollback(schema.prepareDropColumn("main", "t", "a"), "CHECK");
        reject(() -> schema.prepareDropColumn("main", "t", "b"), "столбец x");
        reject(() -> schema.prepareAddColumn("main", "t", new Column("c", () -> "", false, null)), "NOT NULL");
        for (String expr : List.of("NULL", "CURRENT_TIMESTAMP", "random()")) {
            rollback(schema.prepareAddColumn("main", "t", new Column("c", () -> "", false,
                new DefaultValue(expr))), "DEFAULT");
        }
        apply(schema.prepareAddColumn("main", "t", new Column("c", () -> "", false, new DefaultValue("42"))));
    }

    @Test
    void preventsAmbiguousRenameAndReservedNames() {
        sql("CREATE TABLE t(a,b)");
        sql("CREATE TABLE other(c)");
        sql("CREATE VIEW both AS SELECT c FROM t JOIN other");
        rollback(schema.prepareRenameColumn("main", "t", "a", "c"), "неоднозначная");
        reject(() -> schema.prepareRenameColumn("main", "t", "a", "B"), "уже существует");
        reject(() -> schema.prepareCreateView("main", view("SQLITE_hidden", "SELECT 1")), "зарезервировано");
    }

    @Test
    void selfReferenceAndImplicitCompositeKeyPreserveOrderAndAllowConfirmation() {
        var fields = List.of("b", "a");
        var primary = new Constraint(null, PRIMARY_KEY.withColumns(fields));
        var self = new Constraint(null, FOREIGN_KEY.withReference("t", List.of("x", "y"), List.of()));
        var draft = schema.prepareCreateTable(table(List.of(column("a"), column("b"), column("x"), column("y")),
            self, primary, new Constraint(null, UNIQUE.withColumns(fields))));
        assertFalse(draft.warnings().isEmpty());
        apply(draft);
        sql("INSERT INTO t VALUES(1,7,NULL,NULL)");
        sql("INSERT INTO t VALUES(2,7,7,1)");
        var t = schema.readSchema().schemas().getFirst().tables().getFirst();
        reject(() -> schema.prepareDropConstraint("main", t, 0), "внешний ключ");
        apply(schema.prepareDropTable("main", "t"));
    }

    @Test
    void checksOnlyNewReferencesAgainstFullKeyAndPreservesPairs() {
        sql("CREATE TABLE orders(id, tenant_id, number CONSTRAINT num UNIQUE, "
            + "CONSTRAINT pk PRIMARY KEY(tenant_id,id))");
        sql("INSERT INTO orders VALUES(1,7,55)");
        sql("CREATE VIEW names AS SELECT * FROM orders");
        var columns = List.of(column("x"), column("y"));
        var fields = List.of("x", "y");
        for (String column : List.of("id", "number", "missing")) {
            var fk = new Constraint(null, FOREIGN_KEY.withReference("orders", List.of("x"), List.of(column)));
            reject(() -> schema.prepareCreateTable(table(columns, fk)),
                column.equals("missing") ? "orders.missing" : "orders(tenant_id, id)");
        }
        for (String name : List.of("absent", "names")) {
            var fk = new Constraint(null, FOREIGN_KEY.withReference(name, fields, List.of()));
            reject(() -> schema.prepareCreateTable(table(columns, fk)), name);
        }
        for (var target : List.of(List.<String>of(), List.of("id", "tenant_id"))) {
            var fk = new Constraint("link", FOREIGN_KEY.withReference("orders", fields, target));
            apply(schema.prepareCreateTable(table(columns, fk)));
            sql(target.isEmpty() ? "INSERT INTO t VALUES(7,1)" : "INSERT INTO t VALUES(1,7)");
            var tables = schema.readSchema().schemas().getFirst().tables();
            assertEquals(List.of("pk", "num"), tables.getFirst().constraints().stream().map(Constraint::name).toList());
            assertEquals("link", tables.getLast().constraints().getFirst().name());
            reject(() -> schema.prepareAddConstraint("main", "orders",
                new Constraint("NUM", UNIQUE.withColumns(List.of("id")))), "NUM");
            apply(schema.prepareDropTable("main", "t"));
        }
    }

    @Test
    void distinguishesSchemasAndChecksStarsAndTriggerOwnership() {
        sql("ATTACH ':memory:' AS archive");
        sql("CREATE TABLE archive.t(a,b)");
        sql("CREATE TABLE t(a,b)");
        sql("CREATE VIEW all_fields AS SELECT * FROM t");
        sql("CREATE TRIGGER own INSTEAD OF DELETE ON all_fields BEGIN SELECT 1; END");
        rollback(schema.prepareDropColumn("main", "t", "b"), "all_fields");
        apply(schema.prepareDropColumn("archive", "t", "b"));
        var drop = schema.prepareDropView("main", "all_fields");
        assertTrue(drop.warnings().getFirst().contains("триггеры"));
        apply(drop);
        apply(schema.prepareDropTable("main", "t"));
    }

    @Test
    void guardsColumnDefinitionsAndRetainsIntegerKeyGeneration() {
        sql("CREATE TABLE t(id INTEGER PRIMARY KEY, b AS (id*2), c UNIQUE)");
        rollback(schema.prepareAddColumn("main", "t", generated("loop", "loop+1")), "цикл");
        reject(() -> schema.prepareAddColumn("main", "t", new Column("d", () -> "", true,
            new GeneratedValue("id+1", SqliteGeneratedMode.STORED))), "STORED");
        reject(() -> schema.prepareAddColumn("main", "t", new Column("d", () -> "", true,
            new DefaultValue("1) UNIQUE CHECK (1"))), "скобок");
        reject(() -> schema.prepareDropColumn("main", "t", "id"), "PRIMARY KEY");
        reject(() -> schema.prepareDropColumn("main", "t", "c"), "UNIQUE");
        reject(() -> schema.prepareDropIndex("main", "sqlite_autoindex_t_1"), "UNIQUE");
        sql("INSERT INTO t(c) VALUES('one')");
        assertEquals("1", scalar("SELECT id FROM t").toString());
        sql("CREATE TABLE minimal(a, g AS (a*2))");
        reject(() -> schema.prepareDropColumn("main", "minimal", "a"), "обычный столбец");
        reject(() -> schema.prepareAlterColumn("main", "minimal", "a", generated("a", "1")), "обычный столбец");
        reject(() -> schema.prepareAlterColumn("main", "t", "id", generated("id", "c+1")), "PRIMARY KEY");
    }

    @Test
    void rejectsUnknownObjectsAndInvalidNamesBeforeRendering() {
        sql("CREATE TABLE t(a,b)");
        reject(() -> schema.prepareDropTable("absent", "t"), "absent");
        reject(() -> schema.prepareDropView("main", "t"), "Представление");
        reject(() -> schema.prepareDropColumn("main", "t", "z"), "t.z");
        reject(() -> schema.prepareAddColumn("main", "t", column("x\0y")), "нулевой символ");
        reject(() -> schema.prepareCreateIndex("main", "t", new Index("ix", " ", false, null, null)), "ix");
        reject(() -> schema.prepareCreateIndex("main", "t", new Index("ix", "a", false, " ", null)), "WHERE");
    }

    @Test
    void invalidStrictTypesAndGeneratedExpressionsRollBackAlter() {
        sql("CREATE TABLE t(a INTEGER) STRICT");
        rollback(schema.prepareAddColumn("main", "t", new Column("b", () -> "NUMERIC", true, null)), "STRICT");
        rollback(schema.prepareAddColumn("main", "t", column("b")), "STRICT");
        apply(schema.prepareAddColumn("main", "t", new Column("b", () -> "TEXT", true, null)));
        sql("CREATE TABLE ordinary(a)");
        rollback(schema.prepareAddColumn("main", "ordinary", generated("b", "missing+1")), "не найдены");
        rollback(schema.prepareAddColumn("main", "ordinary", generated("b", "b+1")), "цикл");
    }

    @Test
    void viewResolvesNamesInItsOwnSchemaEvenWhenTempShadowsMain() {
        sql("CREATE TABLE t(a)");
        sql("CREATE TEMP TABLE t(b)");
        rollback(schema.prepareCreateView("main", view("bad", "SELECT b FROM t")), "не найдены");
        apply(schema.prepareCreateView("main", view("ok", "SELECT a FROM t")));
        sql("ATTACH ':memory:' AS aux");
        sql("CREATE TABLE aux.t(c)");
        apply(schema.prepareCreateView("aux", view("ok", "SELECT c FROM t")));
        rollback(schema.prepareCreateView("aux", view("bad", "SELECT a FROM t")), "не найдены");
        apply(schema.prepareAddColumn("aux", "t", generated("d", "c+1")));
    }

    @Test
    void tempDependenciesAreVisibleAcrossAttachedSchemas() {
        sql("ATTACH ':memory:' AS aux");
        sql("CREATE TABLE aux.source(a,b)");
        sql("CREATE TABLE log(x)");
        sql("CREATE TEMP VIEW uses_aux AS SELECT b FROM aux.source");
        rollback(schema.prepareDropColumn("aux", "source", "b"), "uses_aux");
        sql("DROP VIEW temp.uses_aux");
        sql("CREATE TEMP TRIGGER log_aux AFTER INSERT ON main.log BEGIN SELECT b FROM aux.source; END");
        reject(() -> schema.prepareDropTable("aux", "source"), "log_aux");
    }

    @Test
    void failedReplacementRestoresOriginalViewAndRows() {
        sql("CREATE TABLE t(a)");
        sql("INSERT INTO t VALUES (42)");
        sql("CREATE VIEW v AS SELECT a FROM t");
        var replacement = schema.prepareReplaceView("main", view("v", "SELECT missing FROM t"));
        rollback(replacement, "не найдены");
        assertEquals("42", scalar("SELECT a FROM v").toString());
        assertEquals("42", scalar("SELECT a FROM t").toString());
        apply(schema.prepareReplaceView("main", view("v", "SELECT a+1 AS a FROM t")));
        assertEquals("43", scalar("SELECT a FROM v").toString());
    }

    @Test
    void rolledBackDropRestoresColumnValuesAndView() {
        sql("CREATE TABLE t(a,b)");
        sql("INSERT INTO t VALUES (1,42)");
        sql("CREATE VIEW v AS SELECT * FROM t");
        rollback(schema.prepareDropColumn("main", "t", "b"), "представление v");
        assertEquals("42", scalar("SELECT b FROM v").toString());
        assertEquals("42", scalar("SELECT b FROM t").toString());
    }

    @Test
    void unrelatedBrokenInsertTriggerDoesNotMaskLossOfForeignKey() {
        sql("CREATE TABLE p(code)");
        sql("CREATE UNIQUE INDEX ux ON p(code)");
        sql("CREATE TABLE c(x REFERENCES p(code))");
        sql("CREATE TRIGGER broken AFTER INSERT ON c BEGIN SELECT * FROM absent; END");
        rollback(schema.prepareDropIndex("main", "ux"), "внешний ключ таблицы c");
        sql("DROP TRIGGER broken");
        sql("INSERT INTO p VALUES(11)");
        sql("INSERT INTO c VALUES(11)");
    }

    @Test
    void protectsExplicitIndexHintsAndSingleQuotedTableReferences() {
        sql("CREATE TABLE t(a)");
        sql("CREATE INDEX ix ON t(a)");
        sql("CREATE VIEW v AS SELECT * FROM 't' INDEXED BY ix");
        rollback(schema.prepareDropIndex("main", "ix"), "представление v");
        rollback(schema.prepareDropTable("main", "t"), "представление v");
    }

    @Test
    void independentDraftsKeepTheirChecksEvenWhenWarningsAreMerged() {
        var key = new Constraint(null, UNIQUE.withColumns(List.of("a")));
        var draft = schema.prepareCreateTable(table(List.of(column("a"), generated("b", "b+1")), key, key));
        assertFalse(draft.warnings().isEmpty());
        var other = schema.prepareCreateView("main", view("other", "SELECT 1"));
        rollback(draft, "цикл");
        apply(other);
    }

    @Test
    void addingColumnCannotBreakPreviouslyValidJoin() {
        sql("CREATE TABLE t(a)");
        sql("CREATE TABLE other(b)");
        sql("CREATE VIEW v AS SELECT b FROM t JOIN other");
        rollback(schema.prepareAddColumn("main", "t", column("b")), "неоднозначная");
        apply(schema.prepareAddColumn("main", "t", column("c")));
    }

    @Test
    void ignoresFunctionNamesAndShadowingCommonTableExpressions() {
        sql("CREATE TABLE t(a, lower)");
        sql("CREATE INDEX ix ON t(lower(a))");
        sql("CREATE VIEW v AS WITH t(a) AS (SELECT 1) SELECT a FROM t");
        apply(schema.prepareDropColumn("main", "t", "lower"));
        apply(schema.prepareDropTable("main", "t"));
        assertEquals("1", scalar("SELECT a FROM v").toString());
    }

    @Test
    void cannotDetachChecksFromTheirDdl() {
        var draft = schema.prepareCreateView("main", view("v", "SELECT 1"));
        var changed = new SchemaChangeDraft("CREATE VIEW bad AS SELECT * FROM absent",
            draft.warnings(), draft.errors(), draft.revision(), draft.verification());
        assertThrows(CoreException.class, () -> schema.applyChange(changed));
        assertTrue(schema.exportDdl().isBlank());
        apply(draft);
    }

    @Test
    void quotedUnknownColumnsAreNotStringLiteralsInDesigner() {
        sql("CREATE TABLE t(a,b)");
        reject(() -> schema.prepareCreateIndex("main", "t", new Index("ix", "\"missing\"", false, null, null)), "missing");
        reject(() -> schema.prepareAddConstraint("main", "t",
            new Constraint("ck", CHECK.withExpression("\"missing\" > 0"))), "missing");
        reject(() -> schema.prepareCreateView("main", view("bad", "SELECT \"missing\" FROM t")), "missing");
        apply(schema.prepareCreateView("main", view("good", "SELECT \"a\" AS \"missing\", 'missing' AS x FROM t")));
        assertEquals("missing", scalar("SELECT \"missing\""));
    }

    @Test
    void droppingColumnCannotTurnViewFieldIntoLiteral() {
        sql("CREATE TABLE t(a,b,spare)");
        sql("INSERT INTO t VALUES (1,'important',3)");
        sql("CREATE VIEW v AS SELECT \"b\", 'spare' AS label FROM t /* spare */");
        rollback(schema.prepareDropColumn("main", "t", "b"), "представление v");
        assertEquals("important", scalar("SELECT b FROM v"));
        apply(schema.prepareDropColumn("main", "t", "spare"));
    }

    @Test
    void preservesDatabaseDetailsDuringPreviewAndApply() {
        sql("CREATE TABLE t(a)");
        var bad = schema.prepareCreateView("main", view("bad", "SELECT missing FROM t"));
        assertTrue(bad.blocked());
        assertNotNull(bad.failure());
        assertInstanceOf(SQLException.class, bad.failure().getCause());
        assertTrue(bad.failure().getCause().getMessage().contains("missing"));
        sql("CREATE VIEW v AS SELECT a FROM t");
        var change = schema.prepareReplaceView("main", view("v", "SELECT missing FROM t"));
        var failure = assertThrows(CoreException.class, () -> schema.applyChange(change));
        assertInstanceOf(SQLException.class, failure.getCause());
        assertTrue(failure.getCause().getMessage().contains("missing"));
    }

    @Test
    void sqlErrorsKeepDriverCauseAndExplainCommonFailures() {
        sql("CREATE TABLE categories(id INTEGER PRIMARY KEY, name TEXT UNIQUE NOT NULL, "
            + "parent REFERENCES categories(id), CONSTRAINT positive CHECK(id>0))");
        sql("INSERT INTO categories VALUES(1,'private_value',NULL)");
        var duplicate = sqlError("INSERT INTO categories VALUES(2,'private_value',NULL)", "categories.name");
        assertTrue(duplicate.getCause().getMessage().contains("UNIQUE constraint failed: categories.name"));
        assertFalse(duplicate.getMessage().contains("private_value"));
        sqlError("INSERT INTO categories VALUES(1,'x',NULL)", "первичный ключ");
        sqlError("INSERT INTO categories VALUES(2,NULL,NULL)", "обязательный");
        sqlError("INSERT INTO categories VALUES(2,'x',7)", "внешний ключ");
        sqlError("INSERT INTO categories VALUES(-1,'x',NULL)", "CHECK");
        sqlError("SELECT * FROM absent", "absent");
        sqlError("SELECT missing FROM categories", "missing");
        sqlError("SELECT FROM categories", "Синтаксическая");
    }

    private CoreException sqlError(String query, String expected) {
        var error = assertThrows(CoreException.class, () -> sql(query));
        var jdbc = assertInstanceOf(SQLException.class, error.getCause());
        assertEquals(jdbc.getErrorCode(), error.vendorCode());
        assertEquals(jdbc.getSQLState(), error.sqlState());
        assertTrue(error.getMessage().contains(expected), error::getMessage);
        return error;
    }

    @Test
    void validatesQuotedPredicatesAndChecksWithoutChangingLiterals() {
        reject(() -> schema.prepareCreateTable(table(List.of(column("a")),
            new Constraint("ck", CHECK.withExpression("\"missing\" > 0")))), "missing");
        sql("CREATE TABLE t(a, \"an\"\"odd`name\")");
        reject(() -> schema.prepareCreateIndex("main", "t",
            new Index("ix", "a", false, "\"missing\" IS NOT NULL", null)), "missing");
        apply(schema.prepareCreateIndex("main", "t",
            new Index("ix", "\"an\"\"odd`name\"", false, "a <> '\"missing\"' /* \"b\" */", null)));
    }

    @Test
    void quotedViewsResolveWithinTargetSchemaAndLeaveNoProbe() {
        sql("CREATE TABLE t(a)");
        sql("CREATE TEMP TABLE t(b)");
        rollback(schema.prepareCreateView("main", view("bad", "SELECT \"b\" FROM t")), "не найдены");
        apply(schema.prepareCreateView("main", view("good", "SELECT \"a\" FROM t")));
        assertEquals("0", scalar("SELECT count(*) FROM sqlite_schema WHERE name GLOB 'dbbrowser_view_*'").toString());
    }
}
