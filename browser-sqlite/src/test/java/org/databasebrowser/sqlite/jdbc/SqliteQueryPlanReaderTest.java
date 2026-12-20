package org.databasebrowser.sqlite.jdbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.util.LinkedHashMap;

import org.databasebrowser.core.domain.plan.ScanNode;
import org.databasebrowser.core.domain.plan.SortNode;
import org.databasebrowser.core.domain.plan.UnknownNode;
import org.databasebrowser.sqlite.jdbc.SqliteQueryPlanReader.PlanRow;

import org.junit.jupiter.api.Test;

class SqliteQueryPlanReaderTest {

    @Test
    void preservesUnknownParentsAndTheOrderOfChildrenAndRoots() {
        var rows = new LinkedHashMap<Integer, PlanRow>();
        rows.put(10, new PlanRow(0, "UNRECOGNIZED OPERATION"));
        rows.put(17, new PlanRow(10, "SCAN items"));
        rows.put(12, new PlanRow(10, "USE TEMP B-TREE FOR ORDER BY"));
        rows.put(20, new PlanRow(99, "SCAN orphan"));

        var plan = SqliteQueryPlanReader.parse(rows);

        assertEquals(2, plan.size());

        var root = assertInstanceOf(UnknownNode.class, plan.getFirst());

        assertEquals("UNRECOGNIZED OPERATION", root.raw());
        assertEquals("items", assertInstanceOf(ScanNode.class, root.children().getFirst()).source());
        assertInstanceOf(SortNode.class, root.children().getLast());
        assertEquals("orphan", assertInstanceOf(ScanNode.class, plan.getLast()).source());
    }
}
