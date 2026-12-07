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
import org.databasebrowser.core.domain.schema.SchemaObjectRef;

public final class ChangeValidator {
    private final BiPredicate<String, String> sameIdentifier;

    public ChangeValidator(BiPredicate<String, String> sameIdentifier) {
        this.sameIdentifier = sameIdentifier;
    }

    public List<FormProblem> target(SchemaObjectRef target) {
        List<FormProblem> problems = new ArrayList<>();
        if (target == null) {
            add(problems, "required", "target", "Укажите объект изменения");
        } else {
            text(target.schema(), "target.schema", problems);
            text(target.name(), "target.name", problems);
        }
        return problems;
    }

    public List<FormProblem> createTable(Table table) {
        List<FormProblem> problems = new ArrayList<>();
        table(table, problems);
        return problems;
    }

    public List<FormProblem> addColumn(Column column, Table existing) {
        List<FormProblem> problems = new ArrayList<>();
        column(column, "column", problems);
        checkDuplicateColumn(existing, null, column, problems);
        return problems;
    }

    public List<FormProblem> alterColumn(String existingName, Column column, Table existing) {
        var problems = dropColumn(existingName, existing);
        column(column, "column", problems);
        checkDuplicateColumn(existing, existingName, column, problems);
        return problems;
    }

    public List<FormProblem> dropColumn(String name, Table existing) {
        List<FormProblem> problems = new ArrayList<>();
        text(name, "originalName", problems);
        if (existing != null && knownName(name) && !contains(names(existing), name)) {
            add(problems, "unknown_column", "originalName", "Столбец не найден");
        }
        return problems;
    }

    public List<FormProblem> createIndex(String tableName, Index index) {
        List<FormProblem> problems = new ArrayList<>();
        text(tableName, "index.table", problems);
        if (index == null) {
            add(problems, "required", "index", "Укажите индекс");
        } else {
            text(index.name(), "index.name", problems);
            if (!knownName(index.terms())) {
                add(problems, "index_term", "index.terms", "Укажите столбцы или выражения");
            }
        }
        return problems;
    }

    public List<FormProblem> view(View view) {
        List<FormProblem> problems = new ArrayList<>();
        if (view == null) {
            add(problems, "required", "view", "Укажите представление");
        } else {
            text(view.name(), "view.name", problems);
            text(view.query(), "view.query", problems);
            checkNames(view.columns(), "view.columns", problems);
        }
        return problems;
    }

    private void checkDuplicateColumn(Table existing, String originalName, Column column, List<FormProblem> problems) {
        if (existing != null && column != null && names(existing).stream().anyMatch(name ->
            sameIdentifier.test(name, column.name())
                && (!knownName(originalName) || !sameIdentifier.test(name, originalName)))) {
            add(problems, "duplicate", "column.name", "Столбец уже существует");
        }
    }

    private void table(Table table, List<FormProblem> problems) {
        if (table == null) {
            add(problems, "required", "table", "Укажите таблицу");
            return;
        }

        text(table.name(), "table.name", problems);
        if (table.columns().isEmpty()) {
            add(problems, "empty", "table.columns", "Добавьте хотя бы один столбец");
        }
        var names = names(table);
        for (int i = 0; i < table.columns().size(); i++) {
            column(table.columns().get(i), "table.columns[" + i + "]", problems);
            duplicate(names, i, "table.columns[" + i + "].name", problems);
        }

        boolean primaryKey = false;
        List<String> constraints = new ArrayList<>();
        for (int i = 0; i < table.constraints().size(); i++) {
            var constraint = table.constraints().get(i);
            String path = "table.constraints[" + i + "]";
            constraint(constraint, names, path, problems);
            if (constraint.kind().primaryKey()) {
                if (primaryKey) {
                    add(problems, "multiple_primary_keys", path, "Укажите один первичный ключ");
                }
                primaryKey = true;
            }
            if (constraint.name() != null) {
                if (contains(constraints, constraint.name())) {
                    add(problems, "duplicate", path + ".name", "Имя ограничения уже используется");
                }
                constraints.add(constraint.name());
            }
        }
    }

    private void constraint(Constraint constraint, List<String> available, String path, List<FormProblem> problems) {
        if (constraint == null) {
            add(problems, "required", path, "Укажите ограничение");
            return;
        }

        if (constraint.name() != null) {
            text(constraint.name(), path + ".name", problems);
        }
        var detail = constraint.detail();
        if (detail instanceof ColumnsDetail key) {
            columns(key.columns(), available, path, problems);
        } else if (detail instanceof ExpressionDetail expression) {
            text(expression.expression(), path + ".expression", problems);
        } else if (detail instanceof ReferenceDetail reference) {
            text(reference.reference(), path + ".referencedTable", problems);
            columns(reference.columns(), available, path, problems);
            checkNames(reference.referencedColumns(), path + ".referencedColumns", problems);
            if (!reference.referencedColumns().isEmpty()
                && reference.columns().size() != reference.referencedColumns().size()) {
                add(problems, "foreign_key_arity", path + ".referencedColumns",
                    "У внешнего ключа и ссылки должно быть одинаковое число столбцов");
            }
        }
    }

    private void columns(List<String> columns, List<String> available, String path, List<FormProblem> problems) {
        String field = path + ".columns";
        if (columns.isEmpty()) {
            add(problems, "empty", field, "Укажите столбцы ограничения");
        }
        checkNames(columns, field, problems);
        for (int i = 0; i < columns.size(); i++) {
            String name = columns.get(i);
            if (available != null && knownName(name) && !contains(available, name)) {
                add(problems, "unknown_column", field + "[" + i + "]", "Столбец не найден");
            }
        }
    }

    private void checkNames(List<String> names, String path, List<FormProblem> problems) {
        for (int i = 0; i < names.size(); i++) {
            String field = path + "[" + i + "]";
            text(names.get(i), field, problems);
            duplicate(names, i, field, problems);
        }
    }

    private void duplicate(List<String> names, int index, String path, List<FormProblem> problems) {
        String name = names.get(index);
        if (knownName(name) && contains(names.subList(0, index), name)) {
            add(problems, "duplicate", path, "Имя уже используется");
        }
    }

    private boolean contains(List<String> names, String name) {
        return names.stream().anyMatch(existing -> knownName(existing) && sameIdentifier.test(existing, name));
    }

    private static List<String> names(Table table) {
        return table.columns().stream().map(Column::name).toList();
    }

    private static void column(Column column, String path, List<FormProblem> problems) {
        if (column == null) {
            add(problems, "required", path, "Укажите столбец");
            return;
        }
        text(column.name(), path + ".name", problems);
        if (column.type().name() == null || !column.type().name().isEmpty()) {
            text(column.type().name(), path + ".type.name", problems);
        }
        if (column.value() instanceof DefaultValue value) {
            text(value.expression(), path + ".defaultExpression", problems);
        } else if (column.value() instanceof GeneratedValue value) {
            text(value.expression(), path + ".generatedExpression", problems);
        }
    }

    private static boolean knownName(String value) {
        return value != null && !value.isBlank() && value.indexOf(0) == -1;
    }

    private static void text(String value, String path, List<FormProblem> problems) {
        if (!knownName(value)) {
            add(problems, "required", path, "Заполните поле");
        }
    }

    private static void add(List<FormProblem> problems, String code, String path, String message) {
        problems.add(new FormProblem(code, path, message));
    }
}
