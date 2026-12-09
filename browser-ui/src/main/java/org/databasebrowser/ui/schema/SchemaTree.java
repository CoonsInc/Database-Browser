package org.databasebrowser.ui.schema;

import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Table;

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
                var node = new TreeItem<>("Представление " + view.name());
                view.triggers().forEach(trigger -> node.getChildren()
                    .add(new TreeItem<>("Триггер " + trigger.name())));
                namespace.getChildren().add(node);
            });
            schema.unattachedTriggers().forEach(trigger -> namespace.getChildren()
                .add(new TreeItem<>("Триггер " + trigger.name())));
            database.getChildren().add(namespace);
        }
        setRoot(database);
    }

    private static TreeItem<String> tableNode(Table table) {
        var item = new TreeItem<>(table.name());
        table.columns().forEach(column -> item.getChildren().add(new TreeItem<>(
            column.name() + (column.type().name().isEmpty() ? "" : " · " + column.type().name()))));
        table.indexes().forEach(index -> item.getChildren().add(new TreeItem<>("Индекс " + index.name())));
        table.triggers().forEach(trigger -> item.getChildren().add(new TreeItem<>("Триггер " + trigger.name())));
        return item;
    }

    private static TreeItem<String> branch(String name) {
        var item = new TreeItem<>(name);
        item.setExpanded(true);
        return item;
    }
}
