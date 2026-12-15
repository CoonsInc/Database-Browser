package org.databasebrowser.ui.schema;

import java.util.Optional;
import javafx.geometry.Insets;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/** Новое имя столбца. */
public final class RenameColumnDialog {
    private RenameColumnDialog() {}

    public static Optional<String> show(Window owner, String current) {
        Dialog<String> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle("Переименовать столбец — " + current);

        TextField name = new TextField();
        name.setPromptText("Новое имя");
        Label error = new Label();
        error.setWrapText(true);
        error.visibleProperty().bind(error.textProperty().isNotEmpty());
        error.managedProperty().bind(error.visibleProperty());

        VBox form = new VBox(10, name, error);
        form.setPrefWidth(420);
        form.setPadding(new Insets(10));
        var pane = dialog.getDialogPane();
        pane.setContent(form);

        ButtonType next = new ButtonType("Предпросмотр", ButtonBar.ButtonData.OK_DONE);
        pane.getButtonTypes().addAll(next, ButtonType.CANCEL);
        dialog.setResultConverter(button -> next.equals(button) ? name.getText().strip() : null);
        pane.lookupButton(next).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            if (name.getText().isBlank()) {
                error.setText("Укажите имя столбца.");
                event.consume();
            } else if (current.equalsIgnoreCase(name.getText().strip())) {
                error.setText("Новое имя совпадает с текущим.");
                event.consume();
            }
        });
        return dialog.showAndWait();
    }
}
