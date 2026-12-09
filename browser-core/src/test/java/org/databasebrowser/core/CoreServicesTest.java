package org.databasebrowser.core;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.util.List;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Schema;
import org.databasebrowser.core.domain.SchemaChangeDraft;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.error.AdapterFailureException;
import org.databasebrowser.core.domain.error.BusyTimeoutException;
import org.databasebrowser.core.domain.error.ChangeOutcomeUnknownException;
import org.databasebrowser.core.port.SchemaChange;
import org.databasebrowser.core.port.SchemaReader;
import org.junit.jupiter.api.Test;

class CoreServicesTest {
    @Test
    void appliesTheShownDraftAndPropagatesAnUnknownOutcome() {
        var revision = new Object();
        var preview = new SchemaChangeDraft("CREATE TABLE t(x)", List.of(), List.of(), revision);
        var adapter = new TestAdapter() {
            @Override
            public SchemaReader schema() {
                return new SchemaReader() {
                    @Override
                    public Database read() {
                        return new Database(List.of(new Schema("main", List.of(), List.of(), List.of())));
                    }

                    @Override
                    public Object getSchemaVersion() {
                        return 0;
                    }

                    @Override
                    public Object getDatabaseVersion() {
                        return revision;
                    }
                };
            }

            @Override
            public SchemaChange schemaChange() {
                return new SchemaChange() {
                    @Override
                    public SchemaChangeDraft prepareCreateTable(String schema, Table table) {
                        return preview;
                    }

                    @Override
                    public void apply(SchemaChangeDraft draft) {
                        assertSame(preview, draft);
                        assertSame(revision, draft.revision());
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
            var draft = schema.prepareCreateTable(table);
            assertSame(preview, draft);
            assertThrows(ChangeOutcomeUnknownException.class, () -> schema.applyChange(draft));
        }
    }

    @Test
    void preservesExpectedDiagnosticsAndSanitizesUnexpectedFailures() {
        var adapter = new TestAdapter();
        try (var browser = TestAdapter.browser(values -> adapter);
             var session = browser.open("test", "one", List.of())) {
            var service = session.sql();
            var diagnostic = new BusyTimeoutException("busy", 5, "safe");
            adapter.executor = (sql, timeout, parameters) -> { throw diagnostic; };
            assertSame(diagnostic, assertThrows(BusyTimeoutException.class,
                () -> service.execute("SELECT 1", Duration.ofSeconds(30))));

            adapter.executor = (sql, timeout, parameters) -> { throw new IllegalStateException("private"); };
            var failure = assertThrows(AdapterFailureException.class,
                () -> service.execute("SELECT 1", Duration.ofSeconds(30)));
            assertFalse(failure.getMessage().contains("private"));
        }
    }
}
