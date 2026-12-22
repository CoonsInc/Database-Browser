package org.databasebrowser.ui.schema;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Index;
import org.databasebrowser.core.domain.Schema;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.Trigger;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.columns.DefaultValue;
import org.databasebrowser.core.domain.columns.GeneratedValue;
import org.databasebrowser.core.domain.constraints.ColumnConstraintKind;
import org.databasebrowser.core.domain.constraints.ColumnsDetail;
import org.databasebrowser.core.domain.constraints.ConstraintKind;
import org.databasebrowser.core.domain.constraints.ExpressionConstraintKind;
import org.databasebrowser.core.domain.constraints.ExpressionDetail;
import org.databasebrowser.core.domain.constraints.ReferenceConstraintKind;
import org.databasebrowser.core.domain.constraints.ReferenceDetail;
import org.jspecify.annotations.Nullable;

/** Краткая справка о выбранном элементе схемы внизу дерева. */
public final class SchemaInfoPanel extends VBox {
    private static final int SHORT_LINE = 140;

    private final Label title = new Label();

    public SchemaInfoPanel() {
        super(3);
        getStyleClass().add("schema-info");
        title.getStyleClass().add("schema-info-title");
        title.setWrapText(true);
        getChildren().add(title);
        setVisible(false);
        setManaged(false);
    }

    public void clear() {
        title.setText("");
        getChildren().remove(1, getChildren().size());
        setVisible(false);
        setManaged(false);
    }

    /**
     * @param node элемент дерева
     * @param database текущий снимок схемы — для подсчётов и уточнений
     */
    public void show(SchemaTree.Node node, @Nullable Database database) {
        if (isFolder(node.kind())) {
            clear();
            return;
        }
        title.setText(node.label());
        getChildren().remove(1, getChildren().size());
        switch (node.kind()) {
            case ROOT -> showRoot(node, database);
            case SCHEMA -> showSchema(node, database);
            case TABLE -> showTable(node);
            case COLUMN -> showColumn(node);
            case CONSTRAINT -> showConstraint(node);
            case INDEX -> showIndex(node);
            case VIEW -> showView(node);
            case TRIGGER -> showTrigger(node);
            default -> {}
        }
        setVisible(true);
        setManaged(true);
    }

    private static boolean isFolder(SchemaTree.Kind kind) {
        return switch (kind) {
            case TABLES, VIEWS, FOLDER -> true;
            default -> false;
        };
    }

    private void showRoot(SchemaTree.Node node, @Nullable Database database) {
        if (database == null) {
            add("База не подключена");
            return;
        }
        long tables = database.schemas().stream().mapToLong(schema -> schema.tables().size()).sum();
        long views = database.schemas().stream().mapToLong(schema -> schema.views().size()).sum();
        add("Подключение · схем: " + database.schemas().size()
            + " · таблиц: " + tables + " · представлений: " + views);
    }

    private void showSchema(SchemaTree.Node node, @Nullable Database database) {
        add("Схема");
        var schema = findSchema(database, node.schemaName());
        if (schema != null) {
            add("Таблиц: " + schema.tables().size()
                + " · представлений: " + schema.views().size()
                + " · отдельных триггеров: " + schema.unattachedTriggers().size());
        }
    }

    private void showTable(SchemaTree.Node node) {
        Table table = node.table();
        if (table == null) {
            return;
        }
        add("Таблица");
        add("Столбцов: " + table.columns().size()
            + " · ограничений: " + table.constraints().size()
            + " · индексов: " + table.indexes().size()
            + " · триггеров: " + table.triggers().size());
        String primaryKey = table.constraints().stream()
            .filter(constraint -> constraint.kind() instanceof ColumnConstraintKind kind && kind.isPrimaryKey())
            .map(ConstraintEditor::describe)
            .collect(Collectors.joining("; "));
        if (!primaryKey.isBlank()) {
            add(shorten("Первичный ключ: " + primaryKey, SHORT_LINE));
        }
    }

    private void showColumn(SchemaTree.Node node) {
        Column column = node.column();
        Table table = node.table();
        if (column == null) {
            return;
        }
        String type = column.type().name().isBlank() ? "не объявлен" : column.type().name();
        title.setText(column.name());
        add("Столбец");
        add("Тип: " + type + " · " + (column.nullable() ? "NULL допускается" : "NOT NULL"));
        if (column.value() instanceof DefaultValue value) {
            add(shorten("По умолчанию: " + value.expression(), SHORT_LINE));
        } else if (column.value() instanceof GeneratedValue value) {
            add(shorten("Вычисляемый: " + value.expression() + " (" + value.mode().type() + ")", SHORT_LINE));
        }
        if (table != null) {
            List<String> participating = new ArrayList<>();
            for (var constraint : table.constraints()) {
                ConstraintKind kind = constraint.kind();
                boolean contains = switch (kind) {
                    case ColumnConstraintKind columns -> columns.detail().columns().contains(column.name());
                    case ReferenceConstraintKind reference -> reference.detail().columns().contains(column.name());
                    case ExpressionConstraintKind ignored -> false;
                };
                if (contains) {
                    participating.add(ConstraintEditor.describe(constraint));
                }
            }
            if (!participating.isEmpty()) {
                add(shorten("Участвует в: " + String.join("; ", participating), SHORT_LINE));
            }
        }
    }

    private void showConstraint(SchemaTree.Node node) {
        Table table = node.table();
        if (table == null || node.constraintIndex() < 0 || node.constraintIndex() >= table.constraints().size()) {
            return;
        }
        Constraint constraint = table.constraints().get(node.constraintIndex());
        ConstraintKind kind = constraint.kind();
        boolean named = constraint.name() != null && !constraint.name().isBlank();
        title.setText(named ? constraint.name().strip() : kind.type());
        add(named ? "Ограничение · тип: " + kind.type() : "Ограничение");
        if (kind.detail() instanceof ColumnsDetail columns) {
            add("Столбцы: " + (columns.columns().isEmpty()
                ? "не указаны" : String.join(", ", columns.columns())));
        } else if (kind.detail() instanceof ExpressionDetail expression) {
            add(shorten("Выражение: " + expression.expression(), SHORT_LINE));
        } else if (kind.detail() instanceof ReferenceDetail reference) {
            String target = reference.reference().isBlank() ? "не указана" : reference.reference();
            add("Связанная таблица: " + target);
            if (!reference.columns().isEmpty()) {
                String columns = String.join(", ", reference.columns());
                String targets = reference.referencedColumns().isEmpty()
                    ? "первичный ключ " + target
                    : String.join(", ", reference.referencedColumns());
                add(shorten("Столбцы ссылки: " + columns + " → " + targets, SHORT_LINE));
            }
        }
    }

    private void showIndex(SchemaTree.Node node) {
        Index index = node.index();
        if (index == null) {
            return;
        }
        add("Индекс · " + (index.unique() ? "уникальный" : "обычный"));
        add(shorten("Столбцы/выражение: " + (index.terms().isBlank() ? "не указаны" : index.terms()), SHORT_LINE));
        if (index.predicate() != null && !index.predicate().isBlank()) {
            add(shorten("Условие WHERE: " + index.predicate(), SHORT_LINE));
        }
    }

    private void showView(SchemaTree.Node node) {
        View view = node.view();
        if (view == null) {
            return;
        }
        add("Представление");
        if (view.columns().isEmpty()) {
            add("Столбцы не указаны");
        } else {
            add(shorten("Столбцы (" + view.columns().size() + "): " + String.join(", ", view.columns()), SHORT_LINE));
        }
    }

    private void showTrigger(SchemaTree.Node node) {
        Trigger trigger = node.trigger();
        if (trigger == null) {
            return;
        }
        String event = trigger.timing().type() + " " + trigger.event().type();
        if (!trigger.event().columns().isEmpty()) {
            event += " OF " + String.join(", ", trigger.event().columns());
        }
        add("Триггер · " + event);
        if (trigger.whenExpression() != null && !trigger.whenExpression().isBlank()) {
            add(shorten("Условие WHEN: " + trigger.whenExpression(), SHORT_LINE));
        }
        if (!trigger.body().isBlank()) {
            add(shorten("Действие: " + trigger.body(), SHORT_LINE));
        }
    }

    private static @Nullable Schema findSchema(@Nullable Database database, @Nullable String name) {
        if (database == null || name == null) {
            return null;
        }
        for (var schema : database.schemas()) {
            if (name.equals(schema.name())) {
                return schema;
            }
        }
        return null;
    }

    private static String shorten(String text, int limit) {
        String line = text == null ? "" : text.strip().replaceAll("\\s+", " ");
        if (line.length() <= limit) {
            return line;
        }
        return line.substring(0, limit - 1).stripTrailing() + "…";
    }

    private void add(String line) {
        Label label = new Label(line);
        label.setWrapText(true);
        label.getStyleClass().add("schema-info-line");
        getChildren().add(label);
    }
}
