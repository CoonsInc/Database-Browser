package org.databasebrowser.core;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.databasebrowser.core.application.schema.ChangeValidator;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Schema;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.constraints.ColumnConstraintKind;
import org.databasebrowser.core.domain.constraints.ColumnsDetail;
import org.databasebrowser.core.domain.constraints.ReferenceConstraintKind;
import org.databasebrowser.core.domain.constraints.ReferenceDetail;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.CoreException;
import org.junit.jupiter.api.Test;

class ChangeValidatorTest {
    private record Key(boolean isPrimaryKey, ColumnsDetail detail) implements ColumnConstraintKind {
        public String type() { return isPrimaryKey ? "PRIMARY KEY" : "UNIQUE"; }
        public Key withColumns(List<String> fields) { return new Key(isPrimaryKey, new ColumnsDetail(fields)); }
    }

    private record Link(ReferenceDetail detail) implements ReferenceConstraintKind {
        public String type() { return "FOREIGN KEY"; }
        public Link withReference(String table, List<String> from, List<String> to) {
            return new Link(new ReferenceDetail(table, from, to));
        }
    }

    private static final List<String> FIELDS = List.of("tenant_id", "id");
    private static final Constraint PK = new Constraint(null, new Key(true, new ColumnsDetail(FIELDS)));
    private static final Constraint UNIQUE = new Constraint(null, new Key(false, new ColumnsDetail(List.of("number"))));
    private final ChangeValidator validator = new ChangeValidator(String::equalsIgnoreCase);
    private final Table orders = table("orders", PK, UNIQUE);
    private final Database db = database(orders);

    private static Database database(Table... tables) {
        return new Database(List.of(new Schema("main", List.of(tables), List.of(), List.of())));
    }

    private static Table table(String name, Constraint... constraints) {
        var fields = List.of("tenant_id", "id", "number").stream().map(n -> new Column(n, () -> "", true, null)).toList();
        return new Table(name, fields, List.of(constraints), List.of(), List.of(), null);
    }

    private static Constraint fk(String parent, List<String> from, String... fields) {
        return new Constraint(null, new Link(new ReferenceDetail(parent, from, List.of(fields))));
    }

    private void reject(Constraint constraint, String reason) {
        var error = assertThrows(CoreException.class,
            () -> validator.validateCreateTable(db, "main", table("items", constraint)));
        assertTrue(error.getMessage().contains(reason), error::getMessage);
    }

    @Test
    void acceptsFullKeyImplicitExplicitAndSelfReferenceBeforePrimaryKey() {
        for (var link : List.of(fk("Orders", FIELDS), fk("orders", FIELDS, "tenant_id", "id"),
            fk("orders", FIELDS, "id", "tenant_id"), fk("items", FIELDS))) {
            assertDoesNotThrow(() -> validator.validateCreateTable(db, "MAIN", table("items", link, PK)));
        }
    }

    @Test
    void distinguishesInvalidReferences() {
        reject(fk("orders", List.of("id"), "id"), "orders(tenant_id, id)");
        reject(fk("orders", List.of("id"), "number"), "полный первичный ключ");
        reject(fk("absent", FIELDS), "absent");
        reject(fk("orders", FIELDS, "id", "absent"), "orders.absent");
        reject(fk("orders", List.of("missing", "id")), "items.missing");
        reject(fk("orders", FIELDS, "id", "ID"), "повторяется");
        reject(fk("orders", List.of("id")), "столько же");
        reject(fk("items", FIELDS), "нет первичного ключа");
    }

    @Test
    void distinguishesInvalidKeysAndWarnsAboutRedundantUnique() {
        reject(new Constraint(null, new Key(true, new ColumnsDetail(List.of("id", "ID")))), "повторяется");
        reject(new Constraint(null, new Key(false, new ColumnsDetail(List.of()))), "Укажите столбцы");
        var error = assertThrows(CoreException.class, () -> validator.validateAddConstraint(db, "main", "orders", PK));
        assertTrue(error.getMessage().contains("уже есть первичный ключ"));
        validator.validateAddConstraint(db, "main", "orders", UNIQUE);
        assertTrue(validator.warnings().getFirst().contains("избыточен"));
    }

    @Test
    void checksConstraintIdentityPositionAmbiguityAndSurvivingReferences() {
        assertThrows(ConflictException.class, () ->
            validator.validateDropConstraint(db, "main", table("orders", PK, UNIQUE), 0));
        assertThrows(CoreException.class, () -> validator.validateDropConstraint(db, "main", orders, 2));
        var ambiguous = table("t", UNIQUE, UNIQUE);
        assertTrue(assertThrows(CoreException.class, () ->
            validator.validateDropConstraint(database(ambiguous), "main", ambiguous, 1)).getMessage().contains("безымянных"));
        for (var link : List.of(fk("orders", FIELDS), fk("orders", List.of("id"), "number"))) {
            var child = table("items", link);
            var snapshot = database(orders, child);
            int position = ((ReferenceDetail) link.kind().detail()).referencedColumns().isEmpty() ? 0 : 1;
            assertTrue(assertThrows(CoreException.class, () ->
                validator.validateDropConstraint(snapshot, "main", orders, position)).getMessage().contains("items"));
            validator.validateDropConstraint(snapshot, "main", child, 0);
            assertTrue(validator.warnings().getLast().contains("orders"));
        }
    }
}
