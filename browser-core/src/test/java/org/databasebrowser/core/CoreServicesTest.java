package org.databasebrowser.core;

import static org.databasebrowser.core.TestAdapter.RUN;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Schema;
import org.databasebrowser.core.domain.SchemaChangeDraft;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.error.AdapterFailureException;
import org.databasebrowser.core.domain.error.BusyTimeoutException;
import org.databasebrowser.core.domain.error.ChangeOutcomeUnknownException;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;
import org.databasebrowser.core.domain.sql.SqlOptions;
import org.databasebrowser.core.port.SchemaChange;
import org.databasebrowser.core.port.SchemaReader;
import org.junit.jupiter.api.Test;

class CoreServicesTest {
    @Test
    void appliesTheShownPlanAndRevisionOnlyOnceEvenAfterUnknownOutcome() {
        var preview = new SchemaChangeDraft("CREATE TABLE t(x)", List.of(), List.of());
        var revision = new Object();
        var adapter = new TestAdapter() {
            @Override
            public SchemaReader schema() {
                return new SchemaReader() {
                    @Override
                    public Database read() {
                        return new Database(List.of(new Schema("main", List.of(), List.of(), List.of())));
                    }

                    @Override
                    public Object revision() {
                        return revision;
                    }
                };
            }

            @Override
            public SchemaChange schemaChange() {
                return new SchemaChange() {
                    @Override
                    public SchemaChangeDraft prepareCreateTable(SchemaObjectRef target, Table table) {
                        return preview;
                    }

                    @Override
                    public void apply(SchemaChangeDraft plan, Object expectedRevision) {
                        assertSame(preview, plan);
                        assertSame(revision, expectedRevision);
                        throw new ChangeOutcomeUnknownException("commit status unknown");
                    }
                };
            }
        };

        try (var browser = TestAdapter.browser(values -> adapter);
             var session = browser.open("test", "test", List.of())) {
            var schema = session.schema();
            var table = new Table("t", List.of(new Column("x", () -> "", true, null)),
                List.of(), List.of(), List.of(), null);
            var preparation = schema.prepareCreateTable(table);
            assertSame(preview, preparation.preview());
            var id = preparation.planId().orElseThrow();
            assertThrows(ChangeOutcomeUnknownException.class, () -> schema.applyChange(id));
            assertThrows(ConflictException.class, () -> schema.applyChange(id));
        }
    }

    @Test
    void preservesExpectedDiagnosticsAndSanitizesUnexpectedFailures() {
        var adapter = new TestAdapter();
        try (var browser = TestAdapter.browser(values -> adapter);
             var session = browser.open("test", "one", List.of())) {
            var service = session.sql();
            var diagnostic = new BusyTimeoutException("busy", 5, "safe");
            adapter.executor = (sql, timeout, atomic, stop, parameters) -> { throw diagnostic; };
            assertSame(diagnostic, assertThrows(BusyTimeoutException.class,
                () -> service.execute(service.newOperationId(), "SELECT 1", SqlOptions.defaults(1), RUN)));

            adapter.executor = (sql, timeout, atomic, stop, parameters) -> { throw new IllegalStateException("private"); };
            var failure = assertThrows(AdapterFailureException.class,
                () -> service.execute(service.newOperationId(), "SELECT 1", SqlOptions.defaults(1), RUN));
            assertFalse(failure.getMessage().contains("private"));
        }
    }
}
