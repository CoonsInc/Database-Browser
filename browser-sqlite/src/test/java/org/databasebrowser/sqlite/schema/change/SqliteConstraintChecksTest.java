package org.databasebrowser.sqlite.schema.change;

import static org.databasebrowser.sqlite.domain.constraints.SqliteConstraintKind.*;
import static org.junit.jupiter.api.Assertions.*;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;

import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.SqlExecutionException;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaCatalog;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaReader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.sqlite.SQLiteConnection;

class SqliteConstraintChecksTest {
    private final SQLiteConnection db = (SQLiteConnection) DriverManager.getConnection("jdbc:sqlite::memory:");
    private final SqliteConstraintChecks checks = new SqliteConstraintChecks(db);
    private final SqliteSchemaCatalog catalog = new SqliteSchemaCatalog(db);

    SqliteConstraintChecksTest() throws SQLException {}

    @AfterEach
    void close() throws SQLException {
        db.close();
    }

    private void sql(String sql) throws SQLException {
        try (var statement = db.createStatement()) {
            statement.execute(sql);
        }
    }

    private void reject(org.junit.jupiter.api.function.Executable action, String reason) {
        var before = catalog.databaseVersion();
        var error = assertThrows(InvalidInputException.class, action);
        assertTrue(error.getMessage().contains(reason), error::getMessage);
        assertEquals(before, catalog.databaseVersion());
    }

    @Test
    void checksCompositeDuplicatesAndNullInEitherPart() throws SQLException {
        sql("CREATE TABLE t(a,b)");
        var pk = new Constraint(null, PRIMARY_KEY.withColumns(List.of("a", "b")));
        sql("INSERT INTO t VALUES (7,1),(7,2)");
        checks.add("main", "t", pk);
        sql("INSERT INTO t VALUES (7,1)");
        reject(() -> checks.add("main", "t", pk), "повторяющиеся");
        sql("INSERT INTO t VALUES (7,NULL)");
        reject(() -> checks.add("main", "t", pk), "t.b");
        sql("INSERT INTO t VALUES (NULL,2)");
        reject(() -> checks.add("main", "t", pk), "t.a");
        reject(() -> checks.required("main", "t", "b"), "NULL");
    }

    @Test
    void acceptsMultipleNullsAndCheckUnknownButRespectsCollationAndFalse() throws SQLException {
        sql("CREATE TABLE t(a TEXT COLLATE NOCASE,b)");
        sql("INSERT INTO t VALUES(NULL,NULL),(NULL,1),('Hello',2)");
        var unique = new Constraint(null, UNIQUE.withColumns(List.of("a")));
        var check = new Constraint(null, CHECK.withExpression("b > 0"));
        checks.add("main", "t", unique);
        checks.add("main", "t", check);
        sql("INSERT INTO t VALUES ('hello',0)");
        reject(() -> checks.add("main", "t", unique), "UNIQUE");
        reject(() -> checks.add("main", "t", check), "CHECK");
    }

    @Test
    void usesParentAffinityAndCollationAndSkipsPartialNulls() throws SQLException {
        sql("CREATE TABLE p(a TEXT COLLATE NOCASE,b TEXT,PRIMARY KEY(a,b))");
        sql("INSERT INTO p VALUES ('abc','1'),('xyz','02')");
        sql("CREATE TABLE t(x TEXT,y INTEGER)");
        sql("INSERT INTO t VALUES ('ABC',1),(NULL,3),('missing',NULL)");
        var fk = new Constraint(null, FOREIGN_KEY.withReference("p", List.of("x", "y"), List.of()));
        checks.add("main", "t", fk);
        checks.add("main", "t", new Constraint(null, FOREIGN_KEY.withReference("p",
            List.of("y", "x"), List.of("b", "a"))));
        sql("INSERT INTO t VALUES ('xyz',2)");
        reject(() -> checks.add("main", "t", fk), "нет родителя p");
    }

    @Test
    void reportsInvalidCheckEvenForEmptyTablesWithJdbcCode() throws SQLException {
        sql("CREATE TABLE t(a)");
        for (String expression : List.of("missing > 1", "a >", "a IN (SELECT 1)")) {
            var revision = catalog.databaseVersion();
            var failure = assertThrows(SqlExecutionException.class, () -> checks.add("main", "t",
                new Constraint(null, CHECK.withExpression(expression))));
            assertTrue(failure.getMessage().contains("CHECK таблицы t"));
            assertNotNull(failure.vendorCode());
            assertEquals(revision, catalog.databaseVersion());
        }
    }

    @Test
    void protectsRowIdentityAndWithoutRowid() throws SQLException {
        for (String declaration : List.of("INTEGER PRIMARY KEY AUTOINCREMENT)", "INTEGER PRIMARY KEY)",
            "INT PRIMARY KEY) WITHOUT ROWID")) {
            sql("CREATE TABLE t(id " + declaration);
            var t = new SqliteSchemaReader(db, catalog).read().schemas().getFirst().tables().getFirst();
            reject(() -> checks.drop("main", t, 0), "PRIMARY KEY");
            sql("DROP TABLE t");
        }
    }
}
