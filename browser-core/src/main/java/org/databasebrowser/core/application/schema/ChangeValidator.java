package org.databasebrowser.core.application.schema;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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
import org.databasebrowser.core.domain.constraints.ColumnsDetail;
import org.databasebrowser.core.domain.constraints.ExpressionDetail;
import org.databasebrowser.core.domain.constraints.ReferenceDetail;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.ResourceNotFoundException;

public final class ChangeValidator {
    private final BiPredicate<String, String> sameIdentifier;

    public ChangeValidator(BiPredicate<String, String> sameIdentifier) {
        this.sameIdentifier = sameIdentifier;
    }

    public void validateCreateTable(Database snapshot, String schema, Table table) {
        validateTable(table);
        requireAvailable(findTable(requireSchema(snapshot, schema), table.name()).isPresent());
    }

    public void validateDropTable(Database snapshot, String schema, String table) {
        requireTable(requireSchema(snapshot, schema), table);
    }

    public void validateAddColumn(Database snapshot, String schema, String table, Column column) {
        validateNewColumn(column, requireTable(requireSchema(snapshot, schema), table));
    }

    public void validateAlterColumn(Database snapshot, String schema, String table, String columnName, Column updated) {
        var original = requireColumn(columnName, requireTable(requireSchema(snapshot, schema), table));
        validateColumn(updated, "column");
        if (!original.name().equals(updated.name())) {
            throw createInvalidFieldException("column.name", "Для смены имени используйте переименование столбца");
        }
    }

    public void validateRenameColumn(Database snapshot, String schema, String table, String oldName, String newName) {
        validateColumnRename(oldName, newName, requireTable(requireSchema(snapshot, schema), table));
    }

    public void validateDropColumn(Database snapshot, String schema, String table, String column) {
        requireColumn(column, requireTable(requireSchema(snapshot, schema), table));
    }

    public void validateAddConstraint(Database snapshot, String schema, String table, Constraint constraint) {
        var existing = requireTable(requireSchema(snapshot, schema), table);
        validateConstraint(constraint, listColumnNames(existing), "constraint");
        String name = constraint.name();
        if (name != null && existing.constraints().stream().map(Constraint::name)
            .anyMatch(existingName -> existingName != null && sameIdentifier.test(existingName, name))) {
            throw createInvalidFieldException("constraint.name", "Имя ограничения уже используется");
        }
    }

    public void validateDropConstraint(Database snapshot, String schema, Table table, int constraintIndex) {
        if (table == null) {
            throw createInvalidFieldException("target.name", "Укажите таблицу");
        }
        var existing = requireTable(requireSchema(snapshot, schema), table.name());
        if (existing != table) {
            throw new ConflictException("Снимок схемы устарел. Выберите ограничение заново");
        }
        if (constraintIndex < 0 || constraintIndex >= existing.constraints().size()) {
            throw createInvalidFieldException("constraint", "Ограничение не найдено");
        }
    }

    public void validateCreateIndex(Database snapshot, String schema, String table, Index index) {
        validateIndexDefinition(table, index);
        var current = requireSchema(snapshot, schema);
        requireTable(current, table);
        requireAvailable(hasIndex(current, index.name()));
    }

    public void validateDropIndex(Database snapshot, String schema, String index) {
        validateTarget(schema, index);
        if (!hasIndex(requireSchema(snapshot, schema), index)) {
            throw new ResourceNotFoundException("Индекс не найден");
        }
    }

    public void validateCreateView(Database snapshot, String schema, View view) {
        validateViewDefinition(view);
        requireAvailable(hasView(requireSchema(snapshot, schema), view.name()));
    }

    public void validateReplaceView(Database snapshot, String schema, View view) {
        validateViewDefinition(view);
        validateDropView(snapshot, schema, view.name());
    }

    public void validateDropView(Database snapshot, String schema, String view) {
        validateTarget(schema, view);
        if (!hasView(requireSchema(snapshot, schema), view)) {
            throw new ResourceNotFoundException("Представление не найдено");
        }
    }

    private Schema requireSchema(Database snapshot, String name) {
        validateText(name, "target.schema");
        return snapshot.schemas().stream().filter(schema -> sameIdentifier.test(schema.name(), name))
            .findFirst().orElseThrow(() -> new InvalidInputException("Укажите существующую схему"));
    }

    private Optional<Table> findTable(Schema schema, String name) {
        return schema.tables().stream().filter(table -> sameIdentifier.test(table.name(), name)).findFirst();
    }

    private Table requireTable(Schema schema, String name) {
        validateText(name, "target.name");
        return findTable(schema, name).orElseThrow(() -> new ResourceNotFoundException("Таблица не найдена"));
    }

    private boolean hasIndex(Schema schema, String name) {
        return schema.tables().stream().flatMap(table -> table.indexes().stream())
            .anyMatch(index -> sameIdentifier.test(index.name(), name));
    }

    private boolean hasView(Schema schema, String name) {
        return schema.views().stream().anyMatch(view -> sameIdentifier.test(view.name(), name));
    }

    private static void requireAvailable(boolean exists) {
        if (exists) {
            throw new ConflictException("Объект с таким именем уже существует");
        }
    }

    private void validateTarget(String schema, String name) {
        validateText(schema, "target.schema");
        validateText(name, "target.name");
    }

    private void validateNewColumn(Column column, Table existing) {
        validateColumn(column, "column");
        checkDuplicateColumn(existing, null, column.name());
    }

    private void validateColumnRename(String oldName, String newName, Table existing) {
        requireColumn(oldName, existing);
        validateText(newName, "column.name");
        checkDuplicateColumn(existing, oldName, newName);
    }

    private Column requireColumn(String name, Table existing) {
        validateText(name, "originalName");
        return existing.columns().stream().filter(column -> sameIdentifier.test(column.name(), name))
            .findFirst().orElseThrow(() -> createInvalidFieldException("originalName", "Столбец не найден"));
    }

    private void validateIndexDefinition(String tableName, Index index) {
        validateText(tableName, "index.table");
        if (index == null) {
            throw createInvalidFieldException("index", "Укажите индекс");
        } else {
            validateText(index.name(), "index.name");
            if (!isValidName(index.terms())) {
                throw createInvalidFieldException("index.terms", "Укажите столбцы или выражения");
            }
        }
    }

    private void validateViewDefinition(View view) {
        if (view == null) {
            throw createInvalidFieldException("view", "Укажите представление");
        } else {
            validateText(view.name(), "view.name");
            validateText(view.query(), "view.query");
            checkNames(view.columns(), "view.columns");
        }
    }

    private void checkDuplicateColumn(Table existing, String originalName, String newName) {
        if (existing != null && listColumnNames(existing).stream().anyMatch(name ->
            sameIdentifier.test(name, newName)
                && (!isValidName(originalName) || !sameIdentifier.test(name, originalName)))) {
            throw createInvalidFieldException("column.name", "Столбец уже существует");
        }
    }

    private void validateTable(Table table) {
        if (table == null) {
            throw createInvalidFieldException("table", "Укажите таблицу");
        }

        validateText(table.name(), "table.name");
        if (table.columns().isEmpty()) {
            throw createInvalidFieldException("table.columns", "Добавьте хотя бы один столбец");
        }
        var names = listColumnNames(table);
        for (int i = 0; i < table.columns().size(); i++) {
            validateColumn(table.columns().get(i), "table.columns[" + i + "]");
            validateUniqueName(names, i, "table.columns[" + i + "].name");
        }

        List<String> constraints = new ArrayList<>();
        for (int i = 0; i < table.constraints().size(); i++) {
            var constraint = table.constraints().get(i);
            String path = "table.constraints[" + i + "]";
            validateConstraint(constraint, names, path);
            if (constraint.name() != null) {
                if (contains(constraints, constraint.name())) {
                    throw createInvalidFieldException(path + ".name", "Имя ограничения уже используется");
                }
                constraints.add(constraint.name());
            }
        }
    }

    private void validateConstraint(Constraint constraint, List<String> available, String path) {
        if (constraint == null) {
            throw createInvalidFieldException(path, "Укажите ограничение");
        }

        if (constraint.name() != null) {
            validateText(constraint.name(), path + ".name");
        }
        var detail = constraint.kind().detail();
        if (detail instanceof ColumnsDetail key) {
            validateColumns(key.columns(), available, path);
        } else if (detail instanceof ExpressionDetail expression) {
            validateText(expression.expression(), path + ".expression");
        } else if (detail instanceof ReferenceDetail reference) {
            validateText(reference.reference(), path + ".referencedTable");
            validateColumns(reference.columns(), available, path);
            checkNames(reference.referencedColumns(), path + ".referencedColumns");
            if (!reference.referencedColumns().isEmpty()
                && reference.columns().size() != reference.referencedColumns().size()) {
                throw createInvalidFieldException(path + ".referencedColumns",
                    "У внешнего ключа и ссылки должно быть одинаковое число столбцов");
            }
        }
    }

    private void validateColumns(List<String> columns, List<String> available, String path) {
        String field = path + ".columns";
        if (columns.isEmpty()) {
            throw createInvalidFieldException(field, "Укажите столбцы ограничения");
        }
        checkNames(columns, field);
        for (int i = 0; i < columns.size(); i++) {
            String name = columns.get(i);
            if (available != null && isValidName(name) && !contains(available, name)) {
                throw createInvalidFieldException(field + "[" + i + "]", "Столбец не найден");
            }
        }
    }

    private void checkNames(List<String> names, String path) {
        for (int i = 0; i < names.size(); i++) {
            String field = path + "[" + i + "]";
            validateText(names.get(i), field);
            validateUniqueName(names, i, field);
        }
    }

    private void validateUniqueName(List<String> names, int index, String path) {
        String name = names.get(index);
        if (isValidName(name) && contains(names.subList(0, index), name)) {
            throw createInvalidFieldException(path, "Имя уже используется");
        }
    }

    private boolean contains(List<String> names, String name) {
        return names.stream().anyMatch(existing -> isValidName(existing) && sameIdentifier.test(existing, name));
    }

    private static List<String> listColumnNames(Table table) {
        return table.columns().stream().map(Column::name).toList();
    }

    private static void validateColumn(Column column, String path) {
        if (column == null) {
            throw createInvalidFieldException(path, "Укажите столбец");
        }
        validateText(column.name(), path + ".name");
        if (column.type().name() == null || !column.type().name().isEmpty()) {
            validateText(column.type().name(), path + ".type.name");
        }
        if (column.value() instanceof DefaultValue value) {
            validateText(value.expression(), path + ".defaultExpression");
        } else if (column.value() instanceof GeneratedValue value) {
            validateText(value.expression(), path + ".generatedExpression");
        }
    }

    private static boolean isValidName(String value) {
        return value != null && !value.isBlank() && value.indexOf(0) == -1;
    }

    private static void validateText(String value, String path) {
        if (!isValidName(value)) {
            throw createInvalidFieldException(path, "Заполните поле");
        }
    }

    private static InvalidInputException createInvalidFieldException(String path, String message) {
        return new InvalidInputException(path + " · " + message);
    }
}
