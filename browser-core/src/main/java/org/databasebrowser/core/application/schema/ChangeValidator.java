package org.databasebrowser.core.application.schema;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Index;
import org.databasebrowser.core.domain.Schema;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.columns.DefaultValue;
import org.databasebrowser.core.domain.columns.GeneratedValue;
import org.databasebrowser.core.domain.constraints.ColumnConstraintKind;
import org.databasebrowser.core.domain.constraints.ColumnsDetail;
import org.databasebrowser.core.domain.constraints.ExpressionDetail;
import org.databasebrowser.core.domain.constraints.ReferenceDetail;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.ResourceNotFoundException;

public final class ChangeValidator {
    private final BiPredicate<String, String> sameIdentifier;
    private final List<String> warnings = new ArrayList<>();

    public ChangeValidator(BiPredicate<String, String> sameIdentifier) {
        this.sameIdentifier = sameIdentifier;
    }

    public List<String> warnings() {
        return List.copyOf(warnings);
    }

    public void validateCreateTable(Database snapshot, String schema, Table table) {
        var current = requireSchema(snapshot, schema);
        if (table == null) {
            throw new InvalidInputException("Укажите таблицу");
        }
        requireAvailable(current, table.name());
        checkNames(table.columns().stream().map(Column::name).toList(), "таблицы " + table.name());
        table.columns().forEach(this::validateColumn);
        if (table.columns().stream().allMatch(ChangeValidator::generated)) {
            throw new InvalidInputException("Добавьте в таблицу " + table.name() + " хотя бы один обычный столбец");
        }
        var previous = new ArrayList<Constraint>();
        for (var constraint : table.constraints()) {
            validateConstraint(current, table, constraint, previous);
            previous.add(constraint);
        }
    }

    public void validateDropTable(Database snapshot, String schema, String table) {
        var current = requireSchema(snapshot, schema);
        var target = requireTable(current, table);
        for (var child : current.tables()) {
            if (child != target) {
                for (var fk : references(child, table)) {
                    throw dependency(table, "внешний ключ таблицы " + child.name() + " " + fk.columns());
                }
            }
        }
    }

    public void validateAddColumn(Database snapshot, String schema, String table, Column column) {
        var existing = requireTable(requireSchema(snapshot, schema), table);
        validateColumn(column);
        checkDuplicateColumn(existing, null, column.name());
    }

    public void validateAlterColumn(Database snapshot, String schema, String table, String columnName, Column updated) {
        var existing = requireTable(requireSchema(snapshot, schema), table);
        var original = requireColumn(existing, columnName);
        validateColumn(updated);
        if (generated(updated)) {
            requireOrdinaryColumn(existing, original);
            if (contains(primaryKey(existing), columnName)) {
                throw new InvalidInputException("Столбец " + table + "." + columnName
                    + " входит в PRIMARY KEY. Сохраните его обычным столбцом");
            }
        }
        if (!sameIdentifier.test(original.name(), updated.name())) {
            throw new InvalidInputException("Для смены имени " + original.name() + " используйте переименование столбца");
        }
    }

    public void validateRenameColumn(Database snapshot, String schema, String table, String oldName, String newName) {
        var existing = requireTable(requireSchema(snapshot, schema), table);
        requireColumn(existing, oldName);
        validateText(newName, "новое имя столбца");
        checkDuplicateColumn(existing, oldName, newName);
    }

    public void validateDropColumn(Database snapshot, String schema, String table, String column) {
        var current = requireSchema(snapshot, schema);
        var existing = requireTable(current, table);
        var original = requireColumn(existing, column);
        String target = table + "." + column;
        requireOrdinaryColumn(existing, original);
        for (var constraint : existing.constraints()) {
            var detail = constraint.kind().detail();
            if ((detail instanceof ColumnsDetail key && contains(key.columns(), column))
                || (detail instanceof ReferenceDetail fk && contains(fk.columns(), column))) {
                throw dependency(target, constraint.kind().type() + label(constraint));
            }
        }
        for (var child : current.tables()) {
            for (var fk : references(child, table)) {
                if (contains(fk.referencedColumns(), column)) {
                    throw dependency(target, "внешний ключ таблицы " + child.name());
                }
            }
        }
        for (var trigger : existing.triggers()) {
            if (contains(trigger.event().columns(), column)) {
                throw dependency(target, "триггер " + trigger.name() + " (UPDATE OF)");
            }
        }
    }

    private static void requireOrdinaryColumn(Table table, Column original) {
        if (table.columns().stream().noneMatch(c -> c != original && !generated(c))) {
            throw new InvalidInputException("Нельзя убрать обычный столбец " + table.name() + "." + original.name()
                + ". Оставьте хотя бы один обычный столбец");
        }
    }

    private static String label(Constraint constraint) {
        return constraint.name() == null ? "" : " " + constraint.name();
    }

    private static InvalidInputException dependency(String target, String source) {
        return new InvalidInputException("Нельзя удалить " + target + ". Сначала измените " + source);
    }

    private List<ReferenceDetail> references(Table child, String parent) {
        return child.constraints().stream().map(c -> c.kind().detail())
            .filter(ReferenceDetail.class::isInstance).map(ReferenceDetail.class::cast)
            .filter(fk -> sameIdentifier.test(fk.reference(), parent)).toList();
    }

    public void validateAddConstraint(Database snapshot, String schema, String table, Constraint constraint) {
        var current = requireSchema(snapshot, schema);
        var existing = requireTable(current, table);
        validateConstraint(current, existing, constraint, existing.constraints());
    }

    public void validateDropConstraint(Database snapshot, String schema, Table table, int constraintIndex) {
        if (table == null) {
            throw new InvalidInputException("Укажите таблицу");
        }
        var current = requireSchema(snapshot, schema);
        var existing = requireTable(current, table.name());
        if (existing != table) {
            throw new ConflictException("Снимок схемы устарел. Выберите ограничение " + table.name() + " заново");
        }
        if (constraintIndex < 0 || constraintIndex >= existing.constraints().size()) {
            throw new InvalidInputException("В таблице " + table.name() + " нет ограничения с номером " + constraintIndex);
        }
        var selected = existing.constraints().get(constraintIndex);
        String type = selected.kind().type();
        if (selected.name() == null && existing.constraints().stream()
            .filter(c -> c.name() == null && type.equals(c.kind().type())).count() > 1) {
            throw new InvalidInputException("В таблице " + table.name() + " несколько безымянных ограничений "
                + type + ". Для однозначного выбора задайте имена");
        }
        if (selected.kind().detail() instanceof ColumnsDetail key) {
            for (var child : current.tables()) {
                for (var fk : references(child, table.name())) {
                    boolean depends = fk.referencedColumns().isEmpty() ? primary(selected)
                        : sameFields(fk.referencedColumns(), key.columns());
                    if (depends) {
                        throw dependency(type + " таблицы " + table.name(), "внешний ключ таблицы " + child.name());
                    }
                }
            }
        }
        if (selected.kind().detail() instanceof ReferenceDetail fk) {
            warnings.add("Связь " + table.name() + fk.columns() + " с " + fk.reference()
                + (fk.referencedColumns().isEmpty() ? " (первичный ключ)" : fk.referencedColumns())
                + " больше не будет проверяться. Строки сохранятся");
        } else {
            warnings.add("Таблица " + table.name() + " останется без ограничения " + type + label(selected));
        }
    }

    public void validateCreateIndex(Database snapshot, String schema, String table, Index index) {
        var current = requireSchema(snapshot, schema);
        requireTable(current, table);
        if (index == null) {
            throw new InvalidInputException("Укажите индекс таблицы " + table);
        }
        requireAvailable(current, index.name());
        validateText(index.terms(), "столбцы или выражения индекса " + index.name());
        if (index.predicate() != null) {
            validateText(index.predicate(), "условие WHERE индекса " + index.name());
        }
    }

    public void validateDropIndex(Database snapshot, String schema, String index) {
        validateText(index, "имя индекса");
        if (!hasIndex(requireSchema(snapshot, schema), index)) {
            throw new ResourceNotFoundException("Индекс " + schema + "." + index + " не найден. Проверьте имя и вид объекта");
        }
    }

    public void validateCreateView(Database snapshot, String schema, View view) {
        validateViewDefinition(view);
        requireAvailable(requireSchema(snapshot, schema), view.name());
    }

    public void validateReplaceView(Database snapshot, String schema, View view) {
        validateViewDefinition(view);
        validateDropView(snapshot, schema, view.name());
    }

    public void validateDropView(Database snapshot, String schema, String view) {
        validateText(view, "имя представления");
        if (!hasView(requireSchema(snapshot, schema), view)) {
            throw new ResourceNotFoundException("Представление " + schema + "." + view + " не найдено. Проверьте имя и вид объекта");
        }
    }

    private Schema requireSchema(Database snapshot, String name) {
        validateText(name, "имя схемы");
        return snapshot.schemas().stream().filter(schema -> sameIdentifier.test(schema.name(), name))
            .findFirst().orElseThrow(() -> new InvalidInputException("Схема " + name + " не найдена. Выберите существующую схему"));
    }

    private Table requireTable(Schema schema, String name) {
        validateText(name, "имя таблицы");
        return schema.tables().stream().filter(t -> sameIdentifier.test(t.name(), name)).findFirst()
            .orElseThrow(() -> new ResourceNotFoundException("Таблица " + schema.name() + "." + name
                + " не найдена. Проверьте имя и вид объекта"));
    }

    private boolean hasIndex(Schema schema, String name) {
        return schema.tables().stream().flatMap(table -> table.indexes().stream())
            .anyMatch(index -> sameIdentifier.test(index.name(), name));
    }

    private boolean hasView(Schema schema, String name) {
        return schema.views().stream().anyMatch(view -> sameIdentifier.test(view.name(), name));
    }

    private void requireAvailable(Schema schema, String name) {
        validateText(name, "имя объекта схемы");
        if (hasView(schema, name) || hasIndex(schema, name)
            || schema.tables().stream().anyMatch(t -> sameIdentifier.test(t.name(), name))) {
            throw new ConflictException("Имя " + schema.name() + "." + name
                + " уже занято таблицей, представлением или индексом. Выберите другое имя");
        }
    }

    private Column requireColumn(Table table, String name) {
        validateText(name, "имя столбца таблицы " + table.name());
        return table.columns().stream().filter(column -> sameIdentifier.test(column.name(), name))
            .findFirst().orElseThrow(() -> new InvalidInputException("Столбец " + table.name() + "." + name
                + " не найден. Выберите существующий столбец"));
    }

    private void validateViewDefinition(View view) {
        if (view == null) {
            throw new InvalidInputException("Укажите представление");
        }
        validateText(view.name(), "имя представления");
        validateText(view.query(), "запрос представления " + view.name());
        checkNames(view.columns(), "представления " + view.name());
    }

    private void checkDuplicateColumn(Table table, String original, String name) {
        if ((original == null || !sameIdentifier.test(original, name))
            && table.columns().stream().anyMatch(c -> sameIdentifier.test(c.name(), name))) {
            throw new InvalidInputException("Столбец " + table.name() + "." + name + " уже существует. Выберите другое имя");
        }
    }

    private static boolean primary(Constraint constraint) {
        return constraint.kind() instanceof ColumnConstraintKind key && key.isPrimaryKey();
    }

    private static List<String> primaryKey(Table table) {
        return table.constraints().stream().filter(ChangeValidator::primary)
            .map(c -> ((ColumnsDetail) c.kind().detail()).columns()).findFirst().orElse(List.of());
    }

    private void validateConstraint(Schema schema, Table table, Constraint constraint, List<Constraint> previous) {
        if (constraint == null) {
            throw new InvalidInputException("Укажите ограничение таблицы " + table.name());
        }
        String name = constraint.name();
        if (name != null) {
            validateText(name, "имя ограничения таблицы " + table.name());
            if (previous.stream().anyMatch(c -> c.name() != null && sameIdentifier.test(c.name(), name))) {
                throw new InvalidInputException("В таблице " + table.name() + " уже есть ограничение " + name
                    + ". Выберите другое имя");
            }
        }
        String context = constraint.kind().type() + label(constraint) + " таблицы " + table.name();
        switch (constraint.kind().detail()) {
            case ColumnsDetail key -> {
                validateColumns(table, key.columns(), context);
                if (primary(constraint)) {
                    if (previous.stream().anyMatch(ChangeValidator::primary)) {
                        throw new InvalidInputException("В таблице " + table.name()
                            + " уже есть первичный ключ. Объедините поля в один PRIMARY KEY");
                    }
                    for (String field : key.columns()) {
                        if (generated(requireColumn(table, field))) {
                            throw new InvalidInputException("Исключите вычисляемый столбец " + table.name()
                                + "." + field + " из PRIMARY KEY");
                        }
                    }
                } else if (previous.stream().anyMatch(c -> c.kind().detail() instanceof ColumnsDetail other
                    && sameFields(key.columns(), other.columns()))) {
                    warnings.add("Уникальность " + table.name() + key.columns() + " уже проверяется. UNIQUE избыточен");
                }
            }
            case ExpressionDetail expression -> validateText(expression.expression(), "выражение " + context);
            case ReferenceDetail fk -> {
                validateColumns(table, fk.columns(), context);
                validateText(fk.reference(), "родительскую таблицу для " + context);
                if (hasView(schema, fk.reference())) {
                    throw new InvalidInputException("Представление " + fk.reference()
                        + " не может быть родителем для " + context + ". Выберите таблицу с первичным ключом");
                }
                var parent = sameIdentifier.test(table.name(), fk.reference()) ? table : requireTable(schema, fk.reference());
                var pk = primaryKey(parent);
                if (pk.isEmpty()) {
                    throw new InvalidInputException("В таблице " + parent.name()
                        + " нет первичного ключа. Для внешнего ключа " + table.name() + " задайте PRIMARY KEY родителя");
                }
                var target = fk.referencedColumns().isEmpty() ? pk : fk.referencedColumns();
                validateColumns(parent, target, context);
                if (!sameFields(target, pk) || fk.columns().size() != target.size()) {
                    throw new InvalidInputException("Нельзя связать " + table.name() + fk.columns() + " с "
                        + parent.name() + target + ". Укажите полный первичный ключ " + parent.name()
                        + "(" + String.join(", ", pk) + ") и столько же столбцов дочерней таблицы");
                }
            }
        }
    }

    private boolean sameFields(List<String> first, List<String> second) {
        return first.size() == second.size() && first.stream().allMatch(s -> contains(second, s));
    }

    private void validateColumns(Table table, List<String> columns, String context) {
        if (columns.isEmpty()) {
            throw new InvalidInputException("Укажите столбцы для " + context);
        }
        checkNames(columns, context);
        columns.forEach(name -> requireColumn(table, name));
    }

    private void checkNames(List<String> names, String context) {
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            validateText(name, "имя столбца для " + context);
            if (contains(names.subList(0, i), name)) {
                throw new InvalidInputException("Столбец " + name + " повторяется в списке " + context + ". Уберите повтор");
            }
        }
    }

    private boolean contains(List<String> names, String name) {
        return names.stream().anyMatch(existing -> sameIdentifier.test(existing, name));
    }

    private static boolean generated(Column column) {
        return column.value() instanceof GeneratedValue;
    }

    private void validateColumn(Column column) {
        if (column == null) {
            throw new InvalidInputException("Укажите столбец");
        }
        validateText(column.name(), "имя столбца");
        if (!"".equals(column.type().name())) {
            validateText(column.type().name(), "тип столбца " + column.name());
        }
        if (column.value() instanceof DefaultValue value) {
            validateText(value.expression(), "выражение DEFAULT столбца " + column.name());
        } else if (column.value() instanceof GeneratedValue value) {
            validateText(value.expression(), "выражение вычисляемого столбца " + column.name());
        }
    }

    private static void validateText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new InvalidInputException("Укажите " + field);
        }
        if (value.indexOf(0) >= 0) {
            throw new InvalidInputException("Исправьте " + field + ". Удалите нулевой символ");
        }
    }
}
