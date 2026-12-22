package org.databasebrowser.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.columns.GeneratedValue;
import org.databasebrowser.core.domain.connections.ConnectionValue;
import org.databasebrowser.core.domain.error.BusyTimeoutException;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.core.domain.schema.ObjectKind;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;
import org.databasebrowser.core.port.AdapterProvider;
import org.databasebrowser.sqlite.domain.triggers.SqliteTriggerEvent.Kind;

import org.junit.jupiter.api.Test;

class SqliteDialectTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    @Test
    void exposesImmutableChoicesThroughTheAdapter() {
        try (var adapter = memory()) {
            var vocabulary = adapter.vocabulary();
            var groups = List.of(
                vocabulary.availableDataType(),
                vocabulary.availableConstraintKind(),
                vocabulary.availableGeneratedMode(),
                vocabulary.availableTriggerEventKind(),
                vocabulary.availableTriggerTiming()
            );

            for (var choices : groups) {
                assertThrows(UnsupportedOperationException.class, choices::clear);
            }

            assertEquals(List.of(Kind.INSERT, Kind.UPDATE, Kind.DELETE), vocabulary.availableTriggerEventKind());
        }
    }

    @Test
    void rendersExternalTypesAndModesWithoutChangingTheirSpelling() {
        try (var adapter = memory()) {
            var declaredColumns = List.of(
                new Column("id", () -> "INTEGER", false, null),
                new Column("amount", () -> "DECIMAL(10, 2)", true, null),
                new Column("raw", () -> "", true, null),
                new Column("total", () -> "real", true, new GeneratedValue("amount * 2", () -> "stored"))
            );

            var table = new Table("items", declaredColumns, List.of(), List.of(), List.of(), null);
            var changes = adapter.schemaChange();
            var draft = changes.prepareCreateTable("main", table);

            assertFalse(draft.blocked());
            assertEquals("""
                CREATE TABLE "main"."items" (
                    "id" INTEGER NOT NULL,
                    "amount" "DECIMAL(10, 2)",
                    "raw",
                    "total" "real" GENERATED ALWAYS AS (amount * 2) stored
                )""", draft.ddl());

            changes.apply(draft);

            var columns = adapter.schema().read().schemas().getFirst().tables().getFirst().columns();

            assertEquals("DECIMAL(10, 2)", columns.get(1).type().name());
            assertEquals("", columns.get(2).type().name());
            assertEquals("STORED", ((GeneratedValue) columns.get(3).value()).mode().type());

            var invalid = new Column("bad", () -> "INT", true, new GeneratedValue("id + 1", () -> "custom"));

            assertThrows(UnsupportedFeatureException.class, () -> changes.prepareAddColumn("main", "items", invalid));
        }
    }

    @Test
    void preservesQuotedNamesAndTriggerBoundariesInScripts() {
        try (var adapter = memory()) {
            var script = """
                -- ; BEGIN
                CREATE TABLE items ("a""b", [other]);
                CREATE TABLE log (message);
                CREATE TRIGGER capture UPDATE OF "a""b", [other] ON items
                BEGIN
                    INSERT INTO log VALUES ('it''s ; END;');
                    /* ; END; */ INSERT INTO log VALUES (NEW."a""b");
                END;
                INSERT INTO items VALUES ('old', 0);
                UPDATE items SET "a""b" = 'new';
                """;

            try (var cursor = adapter.sql().query(script, TIMEOUT)) {
                assertEquals(2, cursor.rowsAffected().orElseThrow());
            }

            var trigger = adapter.schema().read().schemas().getFirst().tables().getFirst().triggers().getFirst();

            assertEquals("BEFORE", trigger.timing().type());
            assertEquals(Kind.UPDATE, trigger.event().kind());
            assertEquals("UPDATE", trigger.event().type());
            assertEquals(List.of("a\"b", "other"), trigger.event().columns());

            try (var cursor = adapter.sql().query("SELECT message FROM log ORDER BY rowid", TIMEOUT)) {
                var rows = cursor.fetch(3).rows();

                assertEquals("it's ; END;", rows.getFirst().valueAt(0));
                assertEquals("new", rows.getLast().valueAt(0));
            }
        }
    }

    @Test
    void readsTriggerEventsWithoutColumnFilters() {
        try (var adapter = memory()) {
            execute(adapter, """
                CREATE TABLE items (id INTEGER);
                CREATE TRIGGER on_insert AFTER INSERT ON items BEGIN SELECT 1; END;
                CREATE TRIGGER on_update AFTER UPDATE ON items BEGIN SELECT 1; END;
                CREATE TRIGGER on_delete AFTER DELETE ON items BEGIN SELECT 1; END;
                """);

            var triggers = adapter.schema().read().schemas().getFirst().tables().getFirst().triggers();
            var expected = Map.of("on_insert", Kind.INSERT, "on_update", Kind.UPDATE, "on_delete", Kind.DELETE);

            assertEquals(expected.size(), triggers.size());

            for (var trigger : triggers) {
                var event = trigger.event();

                assertEquals(expected.get(trigger.name()), event.kind());
                assertTrue(event.columns().isEmpty());
            }
        }
    }

    @Test
    void distinguishesAttachedObjectsAndRejectsStaleDrafts() {
        try (var adapter = memory()) {
            execute(adapter, "ATTACH DATABASE ':memory:' AS archive");
            execute(adapter, """
                CREATE TABLE main.items (id INTEGER PRIMARY KEY);
                CREATE TABLE archive.items (id INTEGER PRIMARY KEY, label TEXT UNIQUE);
                CREATE TEMP VIEW archived AS SELECT * FROM archive.items;
                """);

            var snapshot = adapter.schema().read();
            var view = new SchemaObjectRef("temp", ObjectKind.VIEW, "archived");
            var target = new SchemaObjectRef("archive", ObjectKind.TABLE, "items");

            assertEquals(List.of(target), snapshot.sqlReferences().get(view));

            var archive = snapshot.schemas().stream().filter(schema -> schema.name().equals("archive"))
                .findFirst().orElseThrow();
            var constraints = archive.tables().getFirst().constraints();

            assertEquals(List.of("PRIMARY KEY", "UNIQUE"), constraints.stream().map(c -> c.kind().type()).toList());

            var changes = adapter.schemaChange();
            var draft = changes.prepareDropTable("main", "items");

            assertFalse(draft.blocked());

            execute(adapter, "CREATE TABLE archive.other (n)");

            assertThrows(ConflictException.class, () -> changes.apply(draft));

            execute(adapter, "INSERT INTO main.items VALUES (1)");
        }
    }

    @Test
    void validatesSettingsAgainWhenApplyingTheDraft() {
        try (var adapter = memory()) {
            execute(adapter, "CREATE TABLE items (id)");

            var changes = adapter.schemaChange();
            var draft = changes.prepareDropTable("main", "items");
            execute(adapter, "PRAGMA foreign_keys = OFF");

            assertTrue(changes.prepareDropTable("main", "items").blocked());
            assertThrows(ConflictException.class, () -> changes.apply(draft));

            execute(adapter, "PRAGMA foreign_keys = ON");
            changes.apply(changes.prepareDropTable("main", "items"));

            assertTrue(adapter.schema().read().schemas().getFirst().tables().isEmpty());
        }
    }

    @Test
    void bindsValuesAndRejectsInvalidParametersInBothExecutionPaths() {
        try (var adapter = memory()) {
            var date = LocalDate.of(2026, 1, 2);

            try (var cursor = adapter.sql().query("SELECT ?, ?, ?", TIMEOUT,
                BigInteger.TEN, new BigDecimal("0.25"), date)) {
                var row = cursor.fetch(1).rows().getFirst();

                assertEquals(BigDecimal.TEN, row.valueAt(0));
                assertEquals(new BigDecimal("0.25"), row.valueAt(1));
                assertEquals(date.toString(), row.valueAt(2));
            }

            assertThrows(InvalidInputException.class, () -> adapter.sql().query("SELECT ?", TIMEOUT));
            assertThrows(InvalidInputException.class,
                () -> adapter.queryPlans().explain("SELECT ?", TIMEOUT, false, Double.NaN));
            assertThrows(UnsupportedFeatureException.class,
                () -> adapter.sql().query("SELECT ?; SELECT 2", TIMEOUT, 1));
        }
    }

    @Test
    void remainsUsableAfterTimeoutAndRestoresBusyTimeout() {
        try (var adapter = memory()) {
            assertThrows(BusyTimeoutException.class, () -> adapter.sql().query("SELECT 1", Duration.ZERO));
            assertThrows(BusyTimeoutException.class,
                () -> adapter.queryPlans().explain("SELECT 1", Duration.ZERO, false));

            try (var cursor = adapter.sql().query("PRAGMA busy_timeout", TIMEOUT)) {
                assertEquals(BigDecimal.valueOf(3000), cursor.fetch(1).rows().getFirst().valueAt(0));
            }

            execute(adapter, "PRAGMA main.busy_timeout = 41");

            assertThrows(InvalidInputException.class, () -> adapter.sql().query("SELECT ?", TIMEOUT));

            try (var cursor = adapter.sql().query("PRAGMA busy_timeout", TIMEOUT)) {
                assertEquals(BigDecimal.valueOf(41), cursor.fetch(1).rows().getFirst().valueAt(0));
            }
        }
    }

    private static void execute(AdapterProvider adapter, String sql) {
        try (var cursor = adapter.sql().query(sql, TIMEOUT)) {
            cursor.fetch(1);
        }
    }

    private static AdapterProvider memory() {
        return new SqliteAdapterFactory().connect(List.of(new ConnectionValue("location", ":memory:")));
    }
}
