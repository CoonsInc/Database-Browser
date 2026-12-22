package org.databasebrowser.ui.schema;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import javafx.beans.binding.Bindings;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.DataType;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.constraints.ConstraintKind;

public final class CreateTableDialog {
    private CreateTableDialog() {}

    /** Собирает описание таблицы; подготовку DDL и предпросмотр делает {@link SchemaChangeFlow}. */
    public static Optional<Table> show(Window owner, List<DataType> types, List<ConstraintKind> kinds,
        Map<String, List<String>> referenceTables) {
        Dialog<Table> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle("Создать таблицу");
        dialog.setResizable(true);

        TextField name = new TextField();
        name.setPromptText("Имя таблицы");
        VBox columns = new VBox(8);
        Button add = new Button("Добавить столбец");
        add.setOnAction(event -> addColumn(columns, types));
        add.fire();

        ScrollPane scroll = new ScrollPane(columns);
        scroll.setFitToWidth(true);
        scroll.setPrefViewportHeight(125);
        ListView<Constraint> constraints = new ListView<>();
        constraints.setPrefHeight(100);
        constraints.setCellFactory(list -> new ListCell<>() {
            @Override
            protected void updateItem(Constraint constraint, boolean empty) {
                super.updateItem(constraint, empty);
                setText(empty || constraint == null ? null : ConstraintEditor.describe(constraint));
            }
        });
        Button addConstraint = new Button("Добавить ограничение…");
        addConstraint.setOnAction(event -> ConstraintEditor.show(dialog.getDialogPane().getScene().getWindow(),
            kinds, columnInputs(columns).stream().map(ColumnInput::columnName)
                .filter(columnName -> !columnName.isBlank()).distinct().toList(), referenceTables)
            .ifPresent(constraints.getItems()::add));
        Button removeConstraint = new Button("Убрать ограничение");
        removeConstraint.disableProperty().bind(constraints.getSelectionModel().selectedItemProperty().isNull());
        removeConstraint.setOnAction(event -> constraints.getItems().remove(constraints.getSelectionModel().getSelectedIndex()));
        Label error = new Label();
        error.setWrapText(true);
        error.visibleProperty().bind(error.textProperty().isNotEmpty());
        error.managedProperty().bind(error.visibleProperty());
        VBox form = new VBox(10, name, scroll, add, addConstraint, constraints, removeConstraint, error);
        form.setPrefWidth(590);
        form.setPadding(new Insets(10));
        var pane = dialog.getDialogPane();
        pane.setContent(form);

        ButtonType next = new ButtonType("Предпросмотр", ButtonBar.ButtonData.OK_DONE);
        pane.getButtonTypes().addAll(next, ButtonType.CANCEL);
        dialog.setResultConverter(button ->
            next.equals(button) ? draft(name.getText(), columns, constraints.getItems()) : null);
        var submit = pane.lookupButton(next);
        submit.addEventFilter(ActionEvent.ACTION, event -> {
            if (name.getText().isBlank()) {
                error.setText("Укажите имя таблицы.");
                name.requestFocus();
                event.consume();
                return;
            }
            if (columnInputs(columns).stream().anyMatch(column -> column.columnName().isBlank())) {
                error.setText("Укажите имя каждого столбца.");
                event.consume();
            }
        });
        return dialog.showAndWait();
    }

    private static void addColumn(VBox columns, List<DataType> types) {
        var input = new ColumnInput(types);
        var remove = new Button("Убрать");
        remove.disableProperty().bind(Bindings.size(columns.getChildren()).lessThan(2));
        remove.setOnAction(event -> columns.getChildren().remove(input));
        input.getChildren().add(remove);
        columns.getChildren().add(input);
    }

    private static List<ColumnInput> columnInputs(VBox columns) {
        return columns.getChildren().stream().map(ColumnInput.class::cast).toList();
    }

    private static Table draft(String name, VBox columns, List<Constraint> constraints) {
        var fields = columnInputs(columns).stream().map(ColumnInput::column).toList();
        return new Table(name, fields, constraints, List.of(), List.of(), null);
    }
}
