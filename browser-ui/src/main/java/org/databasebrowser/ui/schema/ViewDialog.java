package org.databasebrowser.ui.schema;

import java.util.List;
import java.util.Optional;
import javafx.geometry.Insets;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import org.databasebrowser.core.domain.View;

/** Имя представления и текст запроса; при изменении имя незаполняемое. */
public final class ViewDialog {
    private ViewDialog() {}

    public static Optional<View> create(Window owner) {
        return show(owner, "Создать представление", "", true, "");
    }

    public static Optional<View> edit(Window owner, View current) {
        return show(owner, "Изменить представление — " + current.name(), current.name(), false, current.query());
    }

    private static Optional<View> show(Window owner, String title, String initialName,
        boolean editableName, String initialQuery) {
        Dialog<View> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle(title);

        TextField name = new TextField(initialName);
        name.setPromptText("Имя представления");
        name.setEditable(editableName);
        TextArea query = new TextArea(initialQuery);
        query.setPromptText("Запрос SELECT");
        query.setPrefRowCount(9);
        query.getStyleClass().add("sql-text");
        Label error = new Label();
        error.setWrapText(true);
        error.visibleProperty().bind(error.textProperty().isNotEmpty());
        error.managedProperty().bind(error.visibleProperty());

        VBox form = new VBox(10, name, query, error);
        form.setPrefWidth(620);
        form.setPadding(new Insets(10));
        var pane = dialog.getDialogPane();
        pane.setContent(form);

        ButtonType next = new ButtonType("Предпросмотр", ButtonBar.ButtonData.OK_DONE);
        pane.getButtonTypes().addAll(next, ButtonType.CANCEL);
        dialog.setResultConverter(button -> next.equals(button)
            ? new View(name.getText().strip(), query.getText().strip(), List.of(), List.of(), null) : null);
        pane.lookupButton(next).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            if (name.getText().isBlank()) {
                error.setText("Укажите имя представления.");
                event.consume();
            } else if (query.getText().isBlank()) {
                error.setText("Укажите запрос представления.");
                event.consume();
            }
        });
        return dialog.showAndWait();
    }
}
