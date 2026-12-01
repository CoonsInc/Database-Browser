package org.databasebrowser.ui;

import java.util.List;
import java.util.Optional;
import javafx.beans.binding.Bindings;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.DataType;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.constraints.ColumnsDetail;
import org.databasebrowser.core.domain.constraints.ConstraintKind;

final class CreateTableDialog {
    private CreateTableDialog() {}

    static Optional<Table> show(Window owner, List<DataType> types, Optional<ConstraintKind> primaryKey) {
        Dialog<Table> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle("Создать таблицу");
        dialog.setResizable(true);

        TextField name = new TextField();
        name.setPromptText("Имя таблицы");
        VBox columns = new VBox(8);
        Button add = new Button("Добавить столбец");
        add.setOnAction(event -> addColumn(columns, types, primaryKey.isPresent()));
        add.fire();

        ScrollPane scroll = new ScrollPane(columns);
        scroll.setFitToWidth(true);
        scroll.setPrefViewportHeight(125);
        VBox form = new VBox(10, name, scroll, add);
        form.setPrefWidth(590);
        form.setPadding(new Insets(10));
        dialog.getDialogPane().setContent(form);

        ButtonType preview = new ButtonType("Предпросмотр", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(preview, ButtonType.CANCEL);
        dialog.setResultConverter(button -> preview.equals(button)
            ? draft(name.getText(), columns, primaryKey) : null);
        return dialog.showAndWait();
    }

    private static void addColumn(VBox columns, List<DataType> types, boolean primaryKey) {
        var input = new ColumnInput(types, primaryKey);
        var remove = new Button("Убрать");
        remove.disableProperty().bind(Bindings.size(columns.getChildren()).lessThan(2));
        remove.setOnAction(event -> columns.getChildren().remove(input));
        input.getChildren().add(remove);
        columns.getChildren().add(input);
    }

    private static Table draft(String name, VBox columns,
        Optional<ConstraintKind> primaryKey) {
        var inputs = columns.getChildren().stream().map(ColumnInput.class::cast).toList();
        var fields = inputs.stream().map(ColumnInput::column).toList();
        var keys = inputs.stream().filter(ColumnInput::primaryKey).map(ColumnInput::columnName).toList();
        List<Constraint> constraints = keys.isEmpty() ? List.of()
            : List.of(new Constraint(null, primaryKey.orElseThrow(), (ColumnsDetail) () -> keys));
        return new Table(name, fields, constraints, List.of(), List.of(), null);
    }
}
