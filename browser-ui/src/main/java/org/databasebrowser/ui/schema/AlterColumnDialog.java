package org.databasebrowser.ui.schema;

import java.util.List;
import java.util.Optional;
import javafx.beans.binding.Bindings;
import javafx.geometry.Insets;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.TextArea;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.DataType;
import org.databasebrowser.core.domain.columns.DefaultValue;
import org.databasebrowser.core.domain.columns.GeneratedMode;
import org.databasebrowser.core.domain.columns.GeneratedValue;

/** Изменение столбца: те же поля, заполнены текущими значениями; имя меняет отдельная команда. */
public final class AlterColumnDialog {
    private AlterColumnDialog() {}

    public static Optional<Column> show(Window owner, List<DataType> types, List<GeneratedMode> modes,
        Column current, String table) {
        Dialog<Column> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle("Изменить столбец — " + current.name() + " (" + table + ")");

        var input = new ColumnInput(types);
        input.setName(current.name());
        input.lockName();
        input.selectType(current.type());
        input.setNotNull(!current.nullable());

        var mode = new ChoiceBox<String>();
        mode.getItems().add("Обычный столбец");
        modes.forEach(m -> mode.getItems().add("Вычисляемый · " + m.type()));
        mode.getSelectionModel().selectFirst();
        var defaultValue = new TextArea();
        var expression = new TextArea();
        for (var field : List.of(defaultValue, expression)) {
            field.setPrefRowCount(3);
            field.setWrapText(true);
            field.managedProperty().bind(field.visibleProperty());
        }
        var label = new Label();
        var normal = mode.getSelectionModel().selectedIndexProperty().isEqualTo(0);
        label.textProperty().bind(Bindings.when(normal)
            .then("DEFAULT (необязательно)").otherwise("Выражение вычисляемого столбца"));
        defaultValue.visibleProperty().bind(normal);
        expression.visibleProperty().bind(normal.not());
        if (current.value() instanceof DefaultValue value) {
            defaultValue.setText(value.expression());
        } else if (current.value() instanceof GeneratedValue value) {
            mode.getSelectionModel().select("Вычисляемый · " + value.mode().type());
            expression.setText(value.expression());
        }
        Label error = new Label();
        error.setWrapText(true);
        error.visibleProperty().bind(error.textProperty().isNotEmpty());
        error.managedProperty().bind(error.visibleProperty());

        VBox form = new VBox(10, input, mode, label, defaultValue, expression, error);
        form.setPrefWidth(560);
        form.setPadding(new Insets(10));
        var pane = dialog.getDialogPane();
        pane.setContent(form);

        ButtonType next = new ButtonType("Предпросмотр", ButtonBar.ButtonData.OK_DONE);
        pane.getButtonTypes().addAll(next, ButtonType.CANCEL);
        dialog.setResultConverter(button -> {
            if (!next.equals(button)) return null;
            if (normal.get()) return ColumnForm.column(input, defaultValue.getText());
            var selected = modes.get(mode.getSelectionModel().getSelectedIndex() - 1);
            var column = input.column();
            return new Column(column.name(), column.type(), column.nullable(),
                new GeneratedValue(expression.getText().strip(), selected));
        });
        pane.lookupButton(next).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            if (!normal.get() && expression.getText().isBlank()) {
                error.setText("Укажите выражение вычисляемого столбца.");
                event.consume();
            }
        });
        return dialog.showAndWait();
    }
}
