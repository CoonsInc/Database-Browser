package org.databasebrowser.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.databasebrowser.core.domain.error.ChangeOutcomeUnknownException;
import org.databasebrowser.core.domain.sql.TransactionState;
import org.databasebrowser.core.port.TransactionManager;
import org.junit.jupiter.api.Test;

class TransactionServiceTest {
    @Test
    void unknownOutcomeBlocksFurtherOperationsButStillClosesAdapter() {
        var closed = new AtomicBoolean();
        var adapter = new TestAdapter() {
            @Override
            public TransactionManager transactions() {
                return new TransactionManager() {
                    public TransactionState state() { return TransactionState.UNKNOWN; }
                    public void setAutoCommit(boolean enabled) { fail(); }
                    public void commit() { fail(); }
                    public void rollback() { fail(); }
                };
            }
        };
        adapter.disconnect = () -> closed.set(true);
        try (var browser = TestAdapter.browser(args -> adapter)) {
            var db = browser.open("test", "test", List.of());
            assertEquals(TransactionState.UNKNOWN, db.transactions().state());
            assertThrows(ChangeOutcomeUnknownException.class, db::checkConnection);
            assertThrows(ChangeOutcomeUnknownException.class, () -> db.transactions().setAutoCommit(true));
            assertThrows(ChangeOutcomeUnknownException.class, db::closeWithReport);
            assertTrue(closed.get());
            assertTrue(db.isClosed());
        }
    }
}
