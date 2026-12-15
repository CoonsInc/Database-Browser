package org.databasebrowser.ui.schema;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javafx.beans.value.ObservableValue;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.input.MouseEvent;
import javafx.scene.text.Text;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.constraints.ColumnConstraintKind;
import org.databasebrowser.core.domain.constraints.ColumnsDetail;
import org.databasebrowser.core.domain.constraints.ReferenceConstraintKind;
import org.databasebrowser.core.domain.constraints.ExpressionDetail;
import org.databasebrowser.core.domain.constraints.ReferenceDetail;

/** Дерево схемы: каждый узел знает вид объекта и ссылку на доменный объект. */
public final class SchemaTree extends TreeView<SchemaTree.Node> {
    public enum Kind { ROOT, SCHEMA, TABLE, COLUMN, CONSTRAINT, INDEX, VIEW, TRIGGER, FOLDER }

    public record Node(Kind kind, String label, String schemaName, Table table, Column column, int constraintIndex) {
        Node(String label) {
            this(Kind.ROOT, label, null, null, null, -1);
        }

        static Node schema(String name) {
            return new Node(Kind.SCHEMA, name, name, null, null, -1);
        }

        static Node table(String schemaName, Table table) {
            return new Node(Kind.TABLE, table.name(), schemaName, table, null, -1);
        }

        static Node column(String schemaName, Table table, String label, Column column) {
            return new Node(Kind.COLUMN, label, schemaName, table, column, -1);
        }

        static Node constraint(String schemaName, Table table, String label, int index) {
            return new Node(Kind.CONSTRAINT, label, schemaName, table, null, index);
        }

        static Node of(Kind kind, String name) {
            return new Node(kind, name, null, null, null, -1);
        }

        String key(String parentKey) {
            return parentKey + "/" + kind + ":" + label;
        }
    }

    public SchemaTree() {
        setCellFactory(view -> new TreeCell<>() {
            @Override
            protected void updateItem(Node node, boolean empty) {
                super.updateItem(node, empty);
                if (empty || node == null) {
                    setText(null);
                    setGraphic(null);
                } else {
                    setText(node.label());
                    // В JavaFX 27 графика TreeItem не переносится в ячейку с кастомным factory — рисуем сами.
                    setGraphic(mark(node));
                }
            }
        });
        addEventFilter(MouseEvent.MOUSE_PRESSED, event -> {
            if (event.isSecondaryButtonDown() && event.getTarget() instanceof TreeCell<?> cell
                && cell.getTreeItem() != null) {
                getSelectionModel().select(cell.getIndex());
            }
        });
        clear();
    }

    public void clear() {
        setRoot(new TreeItem<>(new Node("База не подключена")));
    }

    public Node selectedNode() {
        var selected = getSelectionModel().getSelectedItem();
        return selected == null ? null : selected.getValue();
    }

    /** Собственно свойство выбранного узла — для привязок пунктов меню. */
    public ObservableValue<?> selection() {
        return getSelectionModel().selectedItemProperty();
    }

    /** Перестраивает дерево, восстанавливая ранее раскрытые узлы. */
    public void show(String name, Database snapshot) {
        Set<String> expanded = expandedKeys(getRoot());
        var rootNode = new Node(name);
        var database = branch(expanded, "", rootNode, true);
        var rootKey = rootNode.key("");
        for (var schemaObject : snapshot.schemas()) {
            var schemaNode = Node.schema(schemaObject.name());
            var namespace = branch(expanded, rootKey, schemaNode, true);
            var schemaKey = schemaNode.key(rootKey);
            schemaObject.tables().forEach(table ->
                namespace.getChildren().add(tableNode(expanded, schemaKey, schemaObject.name(), table)));
            schemaObject.views().forEach(view -> {
                var viewNode = Node.of(Kind.VIEW, view.name());
                var node = leaf(viewNode);
                addFolder(expanded, node, viewNode.key(schemaKey), "Триггеры", view.triggers().stream()
                    .map(trigger -> leaf(Node.of(Kind.TRIGGER, trigger.name()))).toList());
                namespace.getChildren().add(node);
            });
            schemaObject.unattachedTriggers().forEach(trigger ->
                namespace.getChildren().add(leaf(Node.of(Kind.TRIGGER, trigger.name()))));
            database.getChildren().add(namespace);
        }
        setRoot(database);
    }

    private TreeItem<Node> tableNode(Set<String> expanded, String parentKey, String schemaName, Table table) {
        var tableNode = Node.table(schemaName, table);
        var item = branch(expanded, parentKey, tableNode, false);
        var tableKey = tableNode.key(parentKey);

        Map<String, List<String>> marks = new LinkedHashMap<>();
        for (var constraint : table.constraints()) {
            var kind = constraint.kind();
            if (kind instanceof ReferenceConstraintKind reference) {
                var detail = reference.detail();
                String mark = "FK → " + detail.reference()
                    + (detail.referencedColumns().isEmpty() ? "" : "(" + String.join(", ", detail.referencedColumns()) + ")");
                detail.columns().forEach(column -> addMark(marks, column, mark));
            } else if (kind instanceof ColumnConstraintKind columns) {
                String mark = switch (columns.type()) {
                    case "PRIMARY KEY" -> "PK";
                    case "UNIQUE" -> "UNIQUE";
                    default -> columns.type();
                };
                columns.detail().columns().forEach(column -> addMark(marks, column, mark));
            }
        }

        var columns = table.columns().stream().map(column -> {
            var label = new StringBuilder(column.name());
            if (!column.type().name().isEmpty()) {
                label.append(" · ").append(column.type().name());
            }
            marks.getOrDefault(column.name(), List.of()).forEach(mark -> label.append(" · ").append(mark));
            if (!column.nullable()) {
                label.append(" · NOT NULL");
            }
            return leaf(Node.column(schemaName, table, label.toString(), column));
        }).toList();
        addFolder(expanded, item, tableKey, "Столбцы", columns);

        var tableConstraints = table.constraints();
        var constraints = new ArrayList<TreeItem<Node>>();
        for (int index = 0; index < tableConstraints.size(); index++) {
            constraints.add(leaf(Node.constraint(schemaName, table, describe(tableConstraints.get(index)), index)));
        }
        addFolder(expanded, item, tableKey, "Ограничения", constraints);
        addFolder(expanded, item, tableKey, "Индексы", table.indexes().stream()
            .map(index -> leaf(Node.of(Kind.INDEX, index.name()))).toList());
        addFolder(expanded, item, tableKey, "Триггеры", table.triggers().stream()
            .map(trigger -> leaf(Node.of(Kind.TRIGGER, trigger.name()))).toList());
        return item;
    }

    /** Подпись ограничения: имя (если есть), вид и его параметры. */
    private static String describe(Constraint constraint) {
        var kind = constraint.kind();
        var label = new StringBuilder();
        if (constraint.name() != null && !constraint.name().isBlank()) {
            label.append(constraint.name()).append(" · ");
        }
        label.append(kind.type());
        if (kind.detail() instanceof ColumnsDetail columns) {
            label.append(" (").append(String.join(", ", columns.columns())).append(")");
        } else if (kind.detail() instanceof ExpressionDetail expression) {
            label.append(" (").append(expression.expression()).append(")");
        } else if (kind.detail() instanceof ReferenceDetail reference) {
            label.append(" (").append(String.join(", ", reference.columns())).append(") → ").append(reference.reference());
            if (!reference.referencedColumns().isEmpty()) {
                label.append("(").append(String.join(", ", reference.referencedColumns())).append(")");
            }
        }
        return label.toString();
    }

    /** Пустая папка не создаётся, непустая раскрыта как до перестроения. */
    private static void addFolder(Set<String> expanded, TreeItem<Node> parent, String parentKey,
        String name, List<TreeItem<Node>> children) {
        if (children.isEmpty()) {
            return;
        }
        var folder = branch(expanded, parentKey, Node.of(Kind.FOLDER, name + " (" + children.size() + ")"), false);
        folder.getChildren().addAll(children);
        parent.getChildren().add(folder);
    }

    private static TreeItem<Node> branch(Set<String> expanded, String parentKey, Node node, boolean defaultExpanded) {
        var item = new TreeItem<>(node);
        item.setExpanded(expanded.isEmpty() ? defaultExpanded : expanded.contains(node.key(parentKey)));
        return item;
    }

    private static TreeItem<Node> leaf(Node node) {
        return new TreeItem<>(node);
    }

    private static Text mark(Node node) {
        String glyph = switch (node.kind()) {
            case TABLE -> "■";
            case COLUMN -> "●";
            case VIEW -> "▲";
            case INDEX -> "◆";
            case TRIGGER -> "★";
            case CONSTRAINT -> "○";
            default -> "";
        };
        if (glyph.isEmpty()) {
            return null;
        }
        var dot = new Text(glyph);
        dot.getStyleClass().add("dot-" + node.kind().name().toLowerCase(Locale.ROOT));
        return dot;
    }

    private static Set<String> expandedKeys(TreeItem<Node> root) {
        Set<String> keys = new HashSet<>();
        if (root != null) {
            collectExpanded(root, "", keys);
        }
        return keys;
    }

    private static void collectExpanded(TreeItem<Node> item, String parentKey, Set<String> keys) {
        String key = item.getValue().key(parentKey);
        if (item.isExpanded()) {
            keys.add(key);
        }
        item.getChildren().forEach(child -> collectExpanded(child, key, keys));
    }

    private static void addMark(Map<String, List<String>> marks, String column, String mark) {
        marks.computeIfAbsent(column, key -> new ArrayList<>()).add(mark);
    }
}
