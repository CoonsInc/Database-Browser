package org.databasebrowser.sqlite.sql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.SqlExecutionException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;

import org.junit.jupiter.api.Test;

class SqliteStatementsTest {

    @Test
    void recognizesWritesAfterCommonTableExpressionsAndEmptyStatements() {
        var input = new SqliteStatements("""
            ; /* ; */ WITH a AS (SELECT ';'), b AS (SELECT * FROM a) INSERT INTO items SELECT * FROM b;;
            WITH c AS (SELECT 'UPDATE') SELECT * FROM c;
            -- ;
            DELETE FROM items; ;
            """);

        assertThrows(InvalidInputException.class, input::single);

        var commands = input.script();

        assertEquals(List.of(true, false, true), commands.stream().map(SqliteStatements.Command::writesRows).toList());
        assertEquals("DELETE FROM items", commands.getLast().sql());
    }

    @Test
    void checksEveryCommandAndSkipsExplainPrefixes() {
        assertThrows(UnsupportedFeatureException.class,
            () -> new SqliteStatements("SELECT 1; EXPLAIN QUERY PLAN PRAGMA foreign_keys").script());
        assertThrows(InvalidInputException.class, () -> new SqliteStatements("SELECT 1; EXPLAIN;").script());
        assertThrows(InvalidInputException.class, () -> new SqliteStatements(";; -- empty"));
        assertThrows(SqlExecutionException.class, () -> new SqliteStatements("SELECT 'unfinished"));

        var input = new SqliteStatements("; /* comment */ SELECT 1");

        assertEquals("EXPLAIN QUERY PLAN SELECT 1", input.estimatedPlanSql());
    }

    @Test
    void comparesOnlyAsciiLettersCaseInsensitively() {
        assertTrue(SqliteIdentifiers.sameIdentifier("Склад_Ab", "Склад_aB"));
        assertFalse(SqliteIdentifiers.sameIdentifier("Склад", "склад"));
        assertTrue(new SqliteStatements("PRAGMA main.[BUSY_TIMEOUT] = 100").isBusyTimeoutPragma());
        assertFalse(new SqliteStatements("SELECT 'PRAGMA busy_timeout'").isBusyTimeoutPragma());
    }
}
