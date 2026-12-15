package org.databasebrowser.ui.schema;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javafx.beans.binding.Bindings;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.DataType;
import org.databasebrowser.core.domain.SchemaChangeDraft;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.constraints.ColumnsDetail;
import org.databasebrowser.core.domain.constraints.ConstraintKind;
import org.databasebrowser.core.domain.constraints.ColumnConstraintKind;
import org.databasebrowser.core.domain.constraints.ExpressionConstraintKind;
import org.databasebrowser.core.domain.constraints.ReferenceConstraintKind;
import org.databasebrowser.core.domain.constraints.ExpressionDetail;
import org.databasebrowser.core.domain.constraints.ReferenceDetail;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.ui.common.BackgroundTasks;
import org.databasebrowser.ui.common.Dialogs;

public final class CreateTableDialog {
    private CreateTableDialog() {}

    public static Optional<SchemaChangeDraft> show(Window owner, List<DataType> types, List<ConstraintKind> kinds,
        BackgroundTasks tasks, Function<Table, SchemaChangeDraft> prepare) {
        Dialog<SchemaChangeDraft> dialog = new Dialog<>();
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
                setText(empty || constraint == null ? null : describe(constraint));
            }
        });
        ChoiceBox<ConstraintKind> kind = new ChoiceBox<>(FXCollections.observableArrayList(kinds));
        kind.setConverter(Dialogs.labels(ConstraintKind::type));
        kind.getSelectionModel().selectFirst();
        Button addConstraint = new Button("Добавить ограничение");
        addConstraint.disableProperty().bind(kind.valueProperty().isNull());
        addConstraint.setOnAction(event -> {
            var names = columnInputs(columns).stream().map(ColumnInput::columnName)
                .filter(nameText -> !nameText.isBlank()).distinct().toList();
            editConstraint(dialog.getDialogPane().getScene().getWindow(), kind.getValue(), names)
                .ifPresent(constraints.getItems()::add);
        });
        Button removeConstraint = new Button("Убрать ограничение");
        removeConstraint.disableProperty().bind(constraints.getSelectionModel().selectedItemProperty().isNull());
        removeConstraint.setOnAction(event -> constraints.getItems().remove(constraints.getSelectionModel().getSelectedIndex()));
        Label error = new Label();
        error.setWrapText(true);
        error.visibleProperty().bind(error.textProperty().isNotEmpty());
        error.managedProperty().bind(error.visibleProperty());
        VBox form = new VBox(10, name, scroll, add, kind, addConstraint, constraints, removeConstraint, error);
        form.setPrefWidth(590);
        form.setPadding(new Insets(10));
        form.disableProperty().bind(tasks.busy());
        var pane = dialog.getDialogPane();
        pane.setContent(form);

        ButtonType preview = new ButtonType("Предпросмотр", ButtonBar.ButtonData.OK_DONE);
        pane.getButtonTypes().addAll(preview, ButtonType.CANCEL);
        dialog.setResultConverter(button -> null);
        var submit = pane.lookupButton(preview);
        submit.disableProperty().bind(tasks.busy());
        submit.addEventFilter(ActionEvent.ACTION, event -> {
            event.consume();
            if (name.getText().isBlank()) {
                error.setText("Укажите имя таблицы.");
                name.requestFocus();
                return;
            }
            if (columnInputs(columns).stream().anyMatch(column -> column.columnName().isBlank())) {
                error.setText("Укажите имя каждого столбца.");
                return;
            }
            error.setText("");
            Table table = draft(name.getText(), columns, constraints.getItems());
            tasks.submit(() -> prepare.apply(table), draft -> {
                if (dialog.isShowing() && confirm(pane.getScene().getWindow(), draft)) {
                    dialog.setResult(draft);
                }
            }, failure -> {
                if (dialog.isShowing()) {
                    error.setText(failure instanceof CoreException e
                        ? e.getMessage() : "Не удалось подготовить SQL.");
                    dialog.getDialogPane().getScene().getWindow().sizeToScene();
                }
            });
        });
        return dialog.showAndWait();
    }

    private static boolean confirm(Window owner, SchemaChangeDraft draft) {
        String messages = Stream.concat(draft.warnings().stream(), draft.errors().stream())
            .collect(Collectors.joining("\n"));
        var apply = new ButtonType("Применить", ButtonBar.ButtonData.OK_DONE);
        return Dialogs.preview(owner, "Изменение схемы", messages, draft.ddl(),
            draft.blocked() ? ButtonType.OK : apply) && !draft.blocked();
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

    private static Optional<Constraint> editConstraint(Window owner, ConstraintKind kind, List<String> columnNames) {
        Dialog<Constraint> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle(kind.type());

        TextField name = new TextField();
        name.setPromptText("Имя ограничения (необязательно)");
        VBox fields = new VBox(8, name);
        ButtonType add = new ButtonType("Добавить", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(add, ButtonType.CANCEL);
        var submit = dialog.getDialogPane().lookupButton(add);

        ListView<String> columns = new ListView<>(FXCollections.observableArrayList(columnNames));
        columns.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        columns.setPrefHeight(130);
        TextField expression = new TextField();
        expression.setPromptText("Выражение SQL");
        TextField target = new TextField();
        target.setPromptText("Таблица");
        TextField targetColumns = new TextField();
        targetColumns.setPromptText("Столбцы таблицы через запятую (необязательно)");

        var noColumns = Bindings.isEmpty(columns.getSelectionModel().getSelectedItems());
        if (kind.detail() instanceof ColumnsDetail) {
            fields.getChildren().add(columns);
            submit.disableProperty().bind(noColumns);
        } else if (kind.detail() instanceof ExpressionDetail) {
            fields.getChildren().add(expression);
            submit.disableProperty().bind(expression.textProperty().isEmpty());
        } else if (kind.detail() instanceof ReferenceDetail) {
            fields.getChildren().addAll(columns, target, targetColumns);
            submit.disableProperty().bind(noColumns.or(target.textProperty().isEmpty()));
        } else {
            throw new IllegalArgumentException("Неизвестный тип параметров ограничения: " + kind.detail().getClass().getName());
        }

        fields.setPrefWidth(390);
        dialog.getDialogPane().setContent(fields);
        dialog.setResultConverter(button -> {
            if (!add.equals(button)) {
                return null;
            }
            var selected = List.copyOf(columns.getSelectionModel().getSelectedItems());
            ConstraintKind filled;
            if (kind instanceof ColumnConstraintKind columnKind) {
                filled = columnKind.withColumns(selected);
            } else if (kind instanceof ExpressionConstraintKind expressionKind) {
                filled = expressionKind.withExpression(expression.getText());
            } else if (kind instanceof ReferenceConstraintKind referenceKind) {
                var referenced = Arrays.stream(targetColumns.getText().split(","))
                    .map(String::strip).filter(value -> !value.isEmpty()).toList();
                filled = referenceKind.withReference(target.getText(), selected, referenced);
            } else {
                throw new IllegalArgumentException("Неизвестный вид ограничения: " + kind.type());
            }
            return new Constraint(name.getText().isBlank() ? null : name.getText(), filled);
        });
        return dialog.showAndWait();
    }

    private static String describe(Constraint constraint) {
        var kind = constraint.kind();
        if (kind.detail() instanceof ColumnsDetail columns) {
            return kind.type() + " (" + String.join(", ", columns.columns()) + ")";
        }
        if (kind.detail() instanceof ExpressionDetail expression) {
            return kind.type() + " (" + expression.expression() + ")";
        }
        if (kind.detail() instanceof ReferenceDetail reference) {
            return kind.type() + " (" + String.join(", ", reference.columns()) + ") → " + reference.reference();
        }
        return kind.type();
    }
}
