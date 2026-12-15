package org.databasebrowser.ui.schema;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.text.Text;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.constraints.ColumnConstraintKind;
import org.databasebrowser.core.domain.constraints.ExpressionConstraintKind;
import org.databasebrowser.core.domain.constraints.ReferenceConstraintKind;

public final class SchemaTree extends TreeView<String> {
    public SchemaTree() {
        clear();
    }

    public void clear() {
        setRoot(new TreeItem<>("База не подключена"));
    }

    public void show(String name, Database snapshot) {
        TreeItem<String> database = branch(name);
        for (var schema : snapshot.schemas()) {
            TreeItem<String> namespace = branch(schema.name());
            schema.tables().forEach(table -> namespace.getChildren().add(tableNode(table)));
            schema.views().forEach(view -> {
                var node = leaf("▲", "dot-view", view.name());
                addFolder(node, "Триггеры", view.triggers().stream()
                    .map(trigger -> leaf("★", "dot-trigger", trigger.name())).toList());
                namespace.getChildren().add(node);
            });
            schema.unattachedTriggers().forEach(trigger -> namespace.getChildren()
                .add(leaf("★", "dot-trigger", trigger.name())));
            database.getChildren().add(namespace);
        }
        setRoot(database);
    }

    private static TreeItem<String> tableNode(Table table) {
        var item = leaf("■", "dot-table", table.name());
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
            return leaf("●", "dot-column", label.toString());
        }).toList();
        addFolder(item, "Столбцы", columns);
        addFolder(item, "Проверки", table.constraints().stream()
            .filter(constraint -> constraint.kind() instanceof ExpressionConstraintKind)
            .map(constraint -> {
                var expression = ((ExpressionConstraintKind) constraint.kind()).detail().expression();
                return constraint.name() == null || constraint.name().isBlank()
                    ? expression : constraint.name() + " · " + expression;
            })
            .map(check -> new TreeItem<>(check)).toList());
        addFolder(item, "Индексы", table.indexes().stream()
            .map(index -> leaf("◆", "dot-index", index.name())).toList());
        addFolder(item, "Триггеры", table.triggers().stream()
            .map(trigger -> leaf("★", "dot-trigger", trigger.name())).toList());
        return item;
    }

    private static void addMark(Map<String, List<String>> marks, String column, String mark) {
        marks.computeIfAbsent(column, key -> new ArrayList<>()).add(mark);
    }

    /** Пустая папка не создаётся, непустая сворачивается под клик. */
    private static void addFolder(TreeItem<String> parent, String name, List<TreeItem<String>> children) {
        if (children.isEmpty()) {
            return;
        }
        var folder = new TreeItem<>(name + " (" + children.size() + ")");
        folder.getChildren().addAll(children);
        parent.getChildren().add(folder);
    }

    private static TreeItem<String> leaf(String mark, String dotStyleClass, String name) {
        var item = new TreeItem<>(name);
        item.setGraphic(dot(mark, dotStyleClass));
        return item;
    }

    /** Фигуры U+25A0/U+25B2/U+25C6/U+2605 есть в базовых шрифтах Windows (Segoe UI, Arial). */
    private static Text dot(String mark, String styleClass) {
        var dot = new Text(mark);
        dot.getStyleClass().add(styleClass);
        return dot;
    }

    private static TreeItem<String> branch(String name) {
        var item = new TreeItem<>(name);
        item.setExpanded(true);
        return item;
    }
}
