package org.databasebrowser.core.application;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import org.databasebrowser.core.application.schema.FormProblem;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.columns.DefaultValue;
import org.databasebrowser.core.domain.columns.GeneratedValue;
import org.databasebrowser.core.domain.constraints.ColumnsDetail;
import org.databasebrowser.core.domain.constraints.ExpressionDetail;
import org.databasebrowser.core.domain.constraints.ReferenceDetail;
import org.databasebrowser.core.domain.schema.change.ChangeKind;
import org.databasebrowser.core.domain.schema.change.ColumnEdit;
import org.databasebrowser.core.domain.schema.change.ConstraintEdit;
import org.databasebrowser.core.domain.schema.change.IndexEdit;
import org.databasebrowser.core.domain.schema.change.SchemaEdit;
import org.databasebrowser.core.domain.schema.change.TableEdit;
import org.databasebrowser.core.domain.schema.change.ViewEdit;

public final class ChangeValidator {
    private final BiPredicate<String, String> sameIdentifier;

    public ChangeValidator(BiPredicate<String, String> sameIdentifier) {
        this.sameIdentifier = sameIdentifier;
    }

    public List<FormProblem> validate(SchemaEdit edit, Table existing) {
        List<FormProblem> problems = new ArrayList<>();
        if (edit == null || edit.target() == null) {
            add(problems, "required", "target", "Укажите объект изменения");
            return problems;
        }

        text(edit.target().schema(), "target.schema", problems);
        text(edit.target().name(), "target.name", problems);
        if (edit instanceof TableEdit change) {
            if (change.kind() == ChangeKind.CREATE_TABLE) {
                table(change.table(), problems);
            }
        } else if (edit instanceof ColumnEdit change) {
            if (change.kind() != ChangeKind.DROP_COLUMN) {
                column(change.column(), "column", problems);
            }
            if (change.kind() != ChangeKind.ADD_COLUMN) {
                text(change.existingName(), "originalName", problems);
                if (existing != null && knownName(change.existingName())
                    && !contains(names(existing), change.existingName())) {
                    add(problems, "unknown_column", "originalName", "Столбец не найден");
                }
            }
            if (existing != null && change.column() != null
                && duplicateColumn(existing, change)) {
                add(problems, "duplicate", "column.name", "Столбец уже существует");
            }
        } else if (edit instanceof ConstraintEdit change) {
            if (change.kind() == ChangeKind.ADD_CONSTRAINT) {
                constraint(change.constraint(), existing == null ? null : names(existing), "constraint", problems);
                if (existing != null && change.constraint() != null) {
                    var constraint = change.constraint();
                    if (constraint.kind().primaryKey()
                        && existing.constraints().stream().anyMatch(key -> key.kind().primaryKey())) {
                        add(problems, "multiple_primary_keys", "constraint", "У таблицы уже есть первичный ключ");
                    }
                    if (constraint.name() != null && contains(existing.constraints().stream()
                        .map(Constraint::name).filter(java.util.Objects::nonNull).toList(), constraint.name())) {
                        add(problems, "duplicate", "constraint.name", "Ограничение уже существует");
                    }
                }
            } else {
                text(change.existingName(), "constraintName", problems);
                if (existing != null && knownName(change.existingName()) && !contains(existing.constraints().stream()
                    .map(Constraint::name).filter(java.util.Objects::nonNull).toList(), change.existingName())) {
                    add(problems, "not_found", "constraintName", "Ограничение не найдено");
                }
            }
        } else if (edit instanceof IndexEdit change) {
            if (change.kind() == ChangeKind.CREATE_INDEX) {
                text(change.tableName(), "index.table", problems);
                if (change.index() == null) {
                    add(problems, "required", "index", "Укажите индекс");
                } else {
                    text(change.index().name(), "index.name", problems);
                    if (!knownName(change.index().terms())) {
                        add(problems, "index_term", "index.terms", "Укажите столбцы или выражения");
                    }
                }
            }
        } else if (edit instanceof ViewEdit change) {
            if (change.kind() != ChangeKind.DROP_VIEW) {
                if (change.view() == null) {
                    add(problems, "required", "view", "Укажите представление");
                } else {
                    text(change.view().name(), "view.name", problems);
                    text(change.view().query(), "view.query", problems);
                    checkNames(change.view().columns(), "view.columns", problems);
                }
            }
        }
        return problems;
    }

    private boolean duplicateColumn(Table existing, ColumnEdit edit) {
        return names(existing).stream().anyMatch(name -> sameIdentifier.test(name, edit.column().name())
            && (edit.kind() == ChangeKind.ADD_COLUMN || !knownName(edit.existingName())
                || !sameIdentifier.test(name, edit.existingName())));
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
