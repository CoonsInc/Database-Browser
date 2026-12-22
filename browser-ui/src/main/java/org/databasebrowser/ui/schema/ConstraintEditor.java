package org.databasebrowser.ui.schema;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.constraints.ColumnConstraintKind;
import org.databasebrowser.core.domain.constraints.ColumnsDetail;
import org.databasebrowser.core.domain.constraints.ConstraintKind;
import org.databasebrowser.core.domain.constraints.ExpressionConstraintKind;
import org.databasebrowser.core.domain.constraints.ExpressionDetail;
import org.databasebrowser.core.domain.constraints.ReferenceConstraintKind;
import org.databasebrowser.core.domain.constraints.ReferenceDetail;
import org.databasebrowser.ui.common.Dialogs;

/** Редактор ограничения: вид из словаря и параметры (столбцы/выражение/ссылка). */
public final class ConstraintEditor {
    private ConstraintEditor() {}

    /**
     * @param referenceTables таблицы текущей схемы и их столбцы для выбора в FOREIGN KEY
     */
    public static Optional<Constraint> show(Window owner, List<ConstraintKind> kinds, List<String> columnNames,
        Map<String, List<String>> referenceTables) {
        Dialog<Constraint> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle("Ограничение");
        dialog.setResizable(true);

        ChoiceBox<ConstraintKind> kind = new ChoiceBox<>(FXCollections.observableArrayList(kinds));
        kind.setConverter(Dialogs.labels(ConstraintKind::type));
        if (!kinds.isEmpty()) {
            kind.getSelectionModel().selectFirst();
        }

        TextField name = new TextField();
        name.setPromptText("Имя ограничения (необязательно)");

        ListView<String> columns = new ListView<>(FXCollections.observableArrayList(columnNames));
        columns.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        columns.setPrefHeight(130);
        columns.setPrefWidth(400);
        TextField expression = new TextField();
        expression.setPromptText("Выражение SQL");

        ComboBox<String> target = new ComboBox<>(FXCollections.observableArrayList(referenceTables.keySet()));
        target.setPromptText("Выберите таблицу");
        target.setPrefWidth(400);
        target.setVisibleRowCount(12);
        ListView<String> targetColumns = new ListView<>();
        targetColumns.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        targetColumns.setPrefHeight(100);
        targetColumns.setPrefWidth(400);
        Label targetColumnsLabel = new Label("Столбцы таблицы (необязательно)");
        targetColumnsLabel.setLabelFor(targetColumns);
        target.valueProperty().addListener((observable, oldValue, selected) -> {
            targetColumns.getItems().setAll(selected == null
                ? List.of() : referenceTables.getOrDefault(selected, List.of()));
            targetColumns.getSelectionModel().clearSelection();
        });
        VBox referenceBox = new VBox(6, target, targetColumnsLabel, targetColumns);

        VBox fields = new VBox(8, kind, name, columns, expression, referenceBox);
        fields.setPrefWidth(480);
        fields.setPadding(new Insets(10));
        kind.valueProperty().addListener((observable, oldValue, selected) -> {
            applyKind(columns, expression, referenceBox, selected);
            resizeToContent(dialog);
        });
        applyKind(columns, expression, referenceBox, kind.getValue());

        var pane = dialog.getDialogPane();
        pane.setContent(fields);
        ButtonType add = new ButtonType("Добавить", ButtonBar.ButtonData.OK_DONE);
        pane.getButtonTypes().addAll(add, ButtonType.CANCEL);
        pane.lookupButton(add).disableProperty().bind(Bindings.createBooleanBinding(() -> {
            ConstraintKind selected = kind.getValue();
            if (selected == null) {
                return true;
            }
            if (selected.detail() instanceof ColumnsDetail) {
                return columns.getSelectionModel().getSelectedItems().isEmpty();
            }
            if (selected.detail() instanceof ExpressionDetail) {
                return expression.getText().isBlank();
            }
            return columns.getSelectionModel().getSelectedItems().isEmpty()
                || target.getValue() == null || target.getValue().isBlank();
        }, kind.valueProperty(), columns.getSelectionModel().getSelectedItems(),
            expression.textProperty(), target.valueProperty()));

        dialog.setResultConverter(button -> {
            if (!add.equals(button)) {
                return null;
            }
            ConstraintKind selected = kind.getValue();
            var chosen = List.copyOf(columns.getSelectionModel().getSelectedItems());
            ConstraintKind filled;
            if (selected instanceof ColumnConstraintKind columnKind) {
                filled = columnKind.withColumns(chosen);
            } else if (selected instanceof ExpressionConstraintKind expressionKind) {
                filled = expressionKind.withExpression(expression.getText().strip());
            } else if (selected instanceof ReferenceConstraintKind referenceKind) {
                var referenced = List.copyOf(targetColumns.getSelectionModel().getSelectedItems());
                String table = target.getValue() == null ? "" : target.getValue().strip();
                filled = referenceKind.withReference(table, chosen, referenced);
            } else {
                return null;
            }
            return new Constraint(name.getText().isBlank() ? null : name.getText().strip(), filled);
        });
        return dialog.showAndWait();
    }

    private static void applyKind(ListView<String> columns, TextField expression,
        VBox referenceBox, ConstraintKind kind) {
        boolean columnsMode = kind != null && kind.detail() instanceof ColumnsDetail;
        boolean expressionMode = kind != null && kind.detail() instanceof ExpressionDetail;
        boolean referenceMode = kind != null && kind.detail() instanceof ReferenceDetail;
        shown(columns, columnsMode || referenceMode);
        shown(expression, expressionMode);
        shown(referenceBox, referenceMode);
    }

    private static void shown(javafx.scene.Node node, boolean visible) {
        node.setVisible(visible);
        node.setManaged(visible);
    }

    /** После смены вида ограничения поля показываются/скрываются — подгоняем высоту окна под содержимое. */
    private static void resizeToContent(Dialog<?> dialog) {
        Platform.runLater(() -> {
            var pane = dialog.getDialogPane();
            if (pane.getScene() == null || !(pane.getScene().getWindow() instanceof Stage stage)
                || !stage.isShowing()) {
                return;
            }
            pane.applyCss();
            stage.sizeToScene();
        });
    }

    /** Человекочитаемая подпись ограничения: имя, вид и его параметры. */
    public static String describe(Constraint constraint) {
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
}
