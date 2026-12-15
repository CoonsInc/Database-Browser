package org.databasebrowser.ui.query;

import java.util.List;
import java.util.Optional;
import javafx.geometry.Orientation;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.control.cell.TextFieldTreeCell;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import org.databasebrowser.core.domain.plan.GroupNode;
import org.databasebrowser.core.domain.plan.PlanNode;
import org.databasebrowser.core.domain.plan.ScanNode;
import org.databasebrowser.core.domain.plan.SearchNode;
import org.databasebrowser.core.domain.plan.SortNode;
import org.databasebrowser.core.domain.plan.detail.AccessPath;
import org.databasebrowser.core.domain.plan.detail.DirectAccess;
import org.databasebrowser.core.domain.plan.detail.IndexAccess;
import org.databasebrowser.core.domain.plan.detail.PlanMethod;
import org.databasebrowser.core.domain.plan.detail.PrimaryKeyAccess;
import org.databasebrowser.ui.common.Dialogs;

final class QueryPlanDialog {
    private QueryPlanDialog() {}

    static void show(Window owner, List<PlanNode> nodes) {
        var root = new TreeItem<PlanNode>();
        root.setExpanded(true);
        nodes.forEach(node -> root.getChildren().add(item(node)));

        var tree = new TreeView<>(root);
        tree.setShowRoot(false);
        tree.setCellFactory(TextFieldTreeCell.forTreeView(Dialogs.labels(QueryPlanDialog::label)));

        var raw = new TextArea();
        raw.setEditable(false);
        raw.setWrapText(true);
        raw.setPrefRowCount(3);
        raw.getStyleClass().add("sql-text");
        var rawLabel = new Label("Исходный вывод EXPLAIN");
        rawLabel.setLabelFor(raw);
        tree.getSelectionModel().selectedItemProperty().addListener((property, previous, selected) ->
            raw.setText(selected == null ? "" : selected.getValue().raw()));
        if (!nodes.isEmpty()) {
            tree.getSelectionModel().selectFirst();
        }

        VBox.setVgrow(raw, Priority.ALWAYS);
        var content = new SplitPane(tree, new VBox(4, rawLabel, raw));
        content.setOrientation(Orientation.VERTICAL);
        content.setDividerPositions(0.75);
        content.setPrefSize(660, 420);

        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle("План запроса");
        dialog.setHeaderText(nodes.isEmpty() ? "План пуст" : null);
        dialog.setResizable(true);
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.OK);
        dialog.showAndWait();
    }

    private static TreeItem<PlanNode> item(PlanNode node) {
        var item = new TreeItem<>(node);
        node.children().forEach(child -> item.getChildren().add(item(child)));
        item.setExpanded(true);
        return item;
    }

    private static String label(PlanNode node) {
        if (node instanceof ScanNode scan) {
            return "Сканирование · " + scan.source() + " · " + accessLabel(scan.accessPath());
        }
        if (node instanceof SearchNode search) {
            return "Поиск · " + search.source() + " · " + accessLabel(search.accessPath()) + " · " + search.condition();
        }
        if (node instanceof SortNode sort) {
            return methodLabel("Сортировка", sort.method());
        }
        if (node instanceof GroupNode group) {
            return methodLabel("Группировка", group.method());
        }
        return node.raw();
    }

    private static String methodLabel(String operation, Optional<PlanMethod> method) {
        return method.map(value -> operation + " · " + value.displayName()).orElse(operation);
    }

    private static String accessLabel(AccessPath path) {
        if (path instanceof IndexAccess index) {
            return (index.covering() ? "покрывающий индекс " : "индекс ") + index.name();
        }
        if (path instanceof PrimaryKeyAccess) {
            return "первичный ключ";
        }
        if (path instanceof DirectAccess) {
            return "прямой доступ";
        }
        return path.displayName();
    }
}
