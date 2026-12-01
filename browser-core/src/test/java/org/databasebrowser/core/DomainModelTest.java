package org.databasebrowser.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.databasebrowser.core.domain.ChangePlan;
import org.databasebrowser.core.domain.DdlOperation;
import org.databasebrowser.core.domain.sql.Row;
import org.junit.jupiter.api.Test;

class DomainModelTest {
    @Test
    void rowKeepsNullAndCopiesBinaryValues() {
        byte[] binary = {1, 2};
        var values = new ArrayList<Object>(Arrays.asList(null, binary));
        var row = new Row(values);
        binary[0] = 9;
        values.clear();

        assertNull(row.valueAt(0));
        assertArrayEquals(new byte[] {1, 2}, (byte[]) row.valueAt(1));
        ((byte[]) row.values().get(1))[1] = 9;
        assertArrayEquals(new byte[] {1, 2}, (byte[]) row.valueAt(1));
        assertThrows(UnsupportedOperationException.class, () -> row.values().add("x"));
    }

    @Test
    void warningsLeavePlanApplicableButErrorsBlockIt() {
        assertFalse(new ChangePlan(List.of(new DdlOperation("CREATE TABLE t (x)", List.of("warning"), List.of())))
            .blocked());
        assertTrue(new ChangePlan(List.of(new DdlOperation("", List.of(), List.of("error")))).blocked());
    }
}
