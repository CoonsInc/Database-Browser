package org.databasebrowser.core.application.schema;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.Index;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.columns.DefaultValue;
import org.databasebrowser.core.domain.columns.GeneratedValue;
import org.databasebrowser.core.domain.constraints.ColumnsDetail;
import org.databasebrowser.core.domain.constraints.ExpressionDetail;
import org.databasebrowser.core.domain.constraints.ReferenceDetail;
import org.databasebrowser.core.domain.error.InvalidInputException;

public final class ChangeValidator {
    private final BiPredicate<String, String> sameIdentifier;

    public ChangeValidator(BiPredicate<String, String> sameIdentifier) {
        this.sameIdentifier = sameIdentifier;
    }

    public void target(String schema, String name) {
        text(schema, "target.schema");
        text(name, "target.name");
    }

    public void createTable(Table table) {
        table(table);
    }

    public void addColumn(Column column, Table existing) {
        column(column, "column");
        checkDuplicateColumn(existing, null, column.name());
    }

    public void renameColumn(String oldName, String newName, Table existing) {
        dropColumn(oldName, existing);
        text(newName, "column.name");
        checkDuplicateColumn(existing, oldName, newName);
    }

    public void dropColumn(String name, Table existing) {
        text(name, "originalName");
        if (existing != null && knownName(name) && !contains(names(existing), name)) {
            throw invalid("originalName", "Столбец не найден");
        }
    }

    public void createIndex(String tableName, Index index) {
        text(tableName, "index.table");
        if (index == null) {
            throw invalid("index", "Укажите индекс");
        } else {
            text(index.name(), "index.name");
            if (!knownName(index.terms())) {
                throw invalid("index.terms", "Укажите столбцы или выражения");
            }
        }
    }

    public void view(View view) {
        if (view == null) {
            throw invalid("view", "Укажите представление");
        } else {
            text(view.name(), "view.name");
            text(view.query(), "view.query");
            checkNames(view.columns(), "view.columns");
        }
    }

    private void checkDuplicateColumn(Table existing, String originalName, String newName) {
        if (existing != null && names(existing).stream().anyMatch(name ->
            sameIdentifier.test(name, newName)
                && (!knownName(originalName) || !sameIdentifier.test(name, originalName)))) {
            throw invalid("column.name", "Столбец уже существует");
        }
    }

    private void table(Table table) {
        if (table == null) {
            throw invalid("table", "Укажите таблицу");
        }

        text(table.name(), "table.name");
        if (table.columns().isEmpty()) {
            throw invalid("table.columns", "Добавьте хотя бы один столбец");
        }
        var names = names(table);
        for (int i = 0; i < table.columns().size(); i++) {
            column(table.columns().get(i), "table.columns[" + i + "]");
            duplicate(names, i, "table.columns[" + i + "].name");
        }

        boolean primaryKey = false;
        List<String> constraints = new ArrayList<>();
        for (int i = 0; i < table.constraints().size(); i++) {
            var constraint = table.constraints().get(i);
            String path = "table.constraints[" + i + "]";
            constraint(constraint, names, path);
            if (constraint.kind().primaryKey()) {
                if (primaryKey) {
                    throw invalid(path, "Укажите один первичный ключ");
                }
                primaryKey = true;
            }
            if (constraint.name() != null) {
                if (contains(constraints, constraint.name())) {
                    throw invalid(path + ".name", "Имя ограничения уже используется");
                }
                constraints.add(constraint.name());
            }
        }
    }

    private void constraint(Constraint constraint, List<String> available, String path) {
        if (constraint == null) {
            throw invalid(path, "Укажите ограничение");
        }

        if (constraint.name() != null) {
            text(constraint.name(), path + ".name");
        }
        var detail = constraint.detail();
        if (detail instanceof ColumnsDetail key) {
            columns(key.columns(), available, path);
        } else if (detail instanceof ExpressionDetail expression) {
            text(expression.expression(), path + ".expression");
        } else if (detail instanceof ReferenceDetail reference) {
            text(reference.reference(), path + ".referencedTable");
            columns(reference.columns(), available, path);
            checkNames(reference.referencedColumns(), path + ".referencedColumns");
            if (!reference.referencedColumns().isEmpty()
                && reference.columns().size() != reference.referencedColumns().size()) {
                throw invalid(path + ".referencedColumns",
                    "У внешнего ключа и ссылки должно быть одинаковое число столбцов");
            }
        }
    }

    private void columns(List<String> columns, List<String> available, String path) {
        String field = path + ".columns";
        if (columns.isEmpty()) {
            throw invalid(field, "Укажите столбцы ограничения");
        }
        checkNames(columns, field);
        for (int i = 0; i < columns.size(); i++) {
            String name = columns.get(i);
            if (available != null && knownName(name) && !contains(available, name)) {
                throw invalid(field + "[" + i + "]", "Столбец не найден");
            }
        }
    }

    private void checkNames(List<String> names, String path) {
        for (int i = 0; i < names.size(); i++) {
            String field = path + "[" + i + "]";
            text(names.get(i), field);
            duplicate(names, i, field);
        }
    }

    private void duplicate(List<String> names, int index, String path) {
        String name = names.get(index);
        if (knownName(name) && contains(names.subList(0, index), name)) {
            throw invalid(path, "Имя уже используется");
        }
    }

    private boolean contains(List<String> names, String name) {
        return names.stream().anyMatch(existing -> knownName(existing) && sameIdentifier.test(existing, name));
    }

    private static List<String> names(Table table) {
        return table.columns().stream().map(Column::name).toList();
    }

    private static void column(Column column, String path) {
        if (column == null) {
            throw invalid(path, "Укажите столбец");
        }
        text(column.name(), path + ".name");
        if (column.type().name() == null || !column.type().name().isEmpty()) {
            text(column.type().name(), path + ".type.name");
        }
        if (column.value() instanceof DefaultValue value) {
            text(value.expression(), path + ".defaultExpression");
        } else if (column.value() instanceof GeneratedValue value) {
            text(value.expression(), path + ".generatedExpression");
        }
    }

    private static boolean knownName(String value) {
        return value != null && !value.isBlank() && value.indexOf(0) == -1;
    }

    private static void text(String value, String path) {
        if (!knownName(value)) {
            throw invalid(path, "Заполните поле");
        }
    }

    private static InvalidInputException invalid(String path, String message) {
        return new InvalidInputException(path + " · " + message);
    }
}
