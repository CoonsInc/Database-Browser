package org.databasebrowser.ui.schema;

import java.util.List;
import java.util.Optional;
import javafx.geometry.Insets;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.DataType;
import org.databasebrowser.core.domain.columns.DefaultValue;

/** Изменение столбца: те же поля, заполнены текущими значениями; имя меняет отдельная команда. */
public final class AlterColumnDialog {
    private AlterColumnDialog() {}

    public static Optional<Column> show(Window owner, List<DataType> types, Column current, String table) {
        Dialog<Column> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle("Изменить столбец — " + current.name() + " (" + table + ")");

        var input = new ColumnInput(types);
        input.setName(current.name());
        input.lockName();
        input.selectType(current.type().name());
        input.setNotNull(!current.nullable());

        TextField defaultValue = new TextField();
        defaultValue.setPromptText("Значение по умолчанию (необязательно)");
        if (current.value() instanceof DefaultValue value) {
            defaultValue.setText(value.expression());
        }
        Label error = new Label();
        error.setWrapText(true);
        error.visibleProperty().bind(error.textProperty().isNotEmpty());
        error.managedProperty().bind(error.visibleProperty());

        VBox form = new VBox(10, input, defaultValue, error);
        form.setPrefWidth(560);
        form.setPadding(new Insets(10));
        var pane = dialog.getDialogPane();
        pane.setContent(form);

        ButtonType next = new ButtonType("Предпросмотр", ButtonBar.ButtonData.OK_DONE);
        pane.getButtonTypes().addAll(next, ButtonType.CANCEL);
        dialog.setResultConverter(button -> next.equals(button)
            ? ColumnForm.column(input, defaultValue.getText()) : null);
        pane.lookupButton(next).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            if (input.columnName().isBlank()) {
                error.setText("Укажите имя столбца.");
                event.consume();
            }
        });
        return dialog.showAndWait();
    }
}
