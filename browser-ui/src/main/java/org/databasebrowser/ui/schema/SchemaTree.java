package org.databasebrowser.ui.schema;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.text.Text;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Index;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.Trigger;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.constraints.ColumnConstraintKind;
import org.databasebrowser.core.domain.constraints.ReferenceConstraintKind;

/** Дерево схемы: каждый узел знает вид объекта и ссылку на доменный объект. */
public final class SchemaTree extends TreeView<SchemaTree.Node> {
    public enum Kind { ROOT, SCHEMA, TABLES, TABLE, COLUMN, CONSTRAINT, INDEX, VIEW, TRIGGER, FOLDER, VIEWS }

    public record Node(Kind kind, String label, String schemaName, Table table, Column column,
        View view, int constraintIndex, Index index, Trigger trigger) {
        Node(Kind kind, String label, String schemaName) {
            this(kind, label, schemaName, null, null, null, -1, null, null);
        }

        Node(String label) {
            this(Kind.ROOT, label, null, null, null, null, -1, null, null);
        }

        static Node schema(String name) {
            return new Node(Kind.SCHEMA, name, name);
        }

        static Node table(String schemaName, Table table) {
            return new Node(Kind.TABLE, table.name(), schemaName, table, null, null, -1, null, null);
        }

        static Node column(String schemaName, Table table, String label, Column column) {
            return new Node(Kind.COLUMN, label, schemaName, table, column, null, -1, null, null);
        }

        static Node constraint(String schemaName, Table table, String label, int index) {
            return new Node(Kind.CONSTRAINT, label, schemaName, table, null, null, index, null, null);
        }

        static Node view(String schemaName, View view) {
            return new Node(Kind.VIEW, view.name(), schemaName, null, null, view, -1, null, null);
        }

        static Node index(String schemaName, Index index) {
            return new Node(Kind.INDEX, index.name(), schemaName, null, null, null, -1, index, null);
        }

        static Node trigger(String schemaName, Trigger trigger) {
            return new Node(Kind.TRIGGER, trigger.name(), schemaName, null, null, null, -1, null, trigger);
        }

        static Node of(Kind kind, String name) {
            return new Node(kind, name, null);
        }

        static Node of(Kind kind, String name, String schemaName) {
            return new Node(kind, name, schemaName);
        }

        String key(String parentKey) {
            return parentKey + "/" + kind + ":" + keyLabel();
        }

        /** Число в подписи папки («Индексы (2)») меняется при обновлении схемы — в ключе его не учитываем. */
        private String keyLabel() {
            if (kind != Kind.TABLES && kind != Kind.VIEWS && kind != Kind.FOLDER) {
                return label;
            }
            int marker = label.lastIndexOf(" (");
            return marker > 0 ? label.substring(0, marker) : label;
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
        // Нажатие по пустому месту дерева сразу снимает выбор (панель скрывается) и гасится,
        // чтобы TreeView не успевал выделить строку на мгновение до отпускания кнопки.
        addEventFilter(MouseEvent.MOUSE_PRESSED, event -> {
            if (event.getButton() == MouseButton.PRIMARY
                && !insideCell(event.getTarget()) && !insideScrollBar(event.getTarget())) {
                getSelectionModel().clearSelection();
                event.consume();
            }
        });
        clear();
    }

    private boolean insideCell(Object target) {
        return inside(target, node -> node instanceof TreeCell<?> cell && cell.getTreeItem() != null);
    }

    private boolean insideScrollBar(Object target) {
        return inside(target, node -> node instanceof ScrollBar);
    }

    private boolean inside(Object target, java.util.function.Predicate<javafx.scene.Node> match) {
        for (var node = target instanceof javafx.scene.Node value ? value : null;
             node != null && node != this; node = node.getParent()) {
            if (match.test(node)) {
                return true;
            }
        }
        return false;
    }

    public void clear() {
        setRoot(new TreeItem<>(new Node("База не подключена")));
    }

    public Node selectedNode() {
        var selected = getSelectionModel().getSelectedItem();
        return selected == null ? null : selected.getValue();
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
            var schemaName = schemaObject.name();
            // Ключи вложенных узлов строятся от фактических родителей (папок), как и в expandedKeys.
            var tablesKey = Node.of(Kind.TABLES, "Таблицы", schemaName).key(schemaKey);
            var tableNodes = schemaObject.tables().stream()
                .map(table -> tableNode(expanded, tablesKey, schemaName, table)).toList();
            addFolder(expanded, namespace, schemaKey, Kind.TABLES, schemaName, "Таблицы", tableNodes);
            var viewsKey = Node.of(Kind.VIEWS, "Представления", schemaName).key(schemaKey);
            var viewNodes = schemaObject.views().stream().map(view -> {
                var viewNode = Node.view(schemaName, view);
                var node = branch(expanded, viewsKey, viewNode, false);
                var viewKey = viewNode.key(viewsKey);
                addFolder(expanded, node, viewKey, Kind.FOLDER, schemaName, "Триггеры",
                    view.triggers().stream()
                        .map(trigger -> leaf(Node.trigger(schemaName, trigger))).toList());
                return node;
            }).toList();
            addFolder(expanded, namespace, schemaKey, Kind.VIEWS, schemaName, "Представления", viewNodes);
            schemaObject.unattachedTriggers().forEach(trigger ->
                namespace.getChildren().add(leaf(Node.trigger(schemaName, trigger))));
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
        addFolder(expanded, item, tableKey, Kind.FOLDER, schemaName, "Столбцы", columns);

        var tableConstraints = table.constraints();
        var constraints = new ArrayList<TreeItem<Node>>();
        for (int index = 0; index < tableConstraints.size(); index++) {
            constraints.add(leaf(Node.constraint(schemaName, table,
                ConstraintEditor.describe(tableConstraints.get(index)), index)));
        }
        addFolder(expanded, item, tableKey, Kind.FOLDER, schemaName, "Ограничения", constraints);
        addFolder(expanded, item, tableKey, Kind.FOLDER, schemaName, "Индексы", table.indexes().stream()
            .map(index -> leaf(Node.index(schemaName, index))).toList());
        addFolder(expanded, item, tableKey, Kind.FOLDER, schemaName, "Триггеры", table.triggers().stream()
            .map(trigger -> leaf(Node.trigger(schemaName, trigger))).toList());
        return item;
    }

    /** Пустая папка не создаётся, непустая раскрыта как до перестроения. */
    private static void addFolder(Set<String> expanded, TreeItem<Node> parent, String parentKey,
        Kind kind, String schemaName, String name, List<TreeItem<Node>> children) {
        if (children.isEmpty()) {
            return;
        }
        var folder = branch(expanded, parentKey,
            new Node(kind, name + " (" + children.size() + ")", schemaName), false);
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
