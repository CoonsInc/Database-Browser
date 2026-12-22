package org.databasebrowser.ui.schema;

import java.util.Optional;
import javafx.beans.binding.Bindings;
import javafx.geometry.Insets;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import org.databasebrowser.core.domain.Index;

public final class CreateIndexDialog {
    private CreateIndexDialog() {}

    public static Optional<Index> show(Window owner, String table) {
        Dialog<Index> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle("Создать индекс — " + table);

        TextField name = new TextField();
        name.setPromptText("Уникальное имя индекса в схеме");
        TextField terms = new TextField();
        terms.setPromptText("Например, column1, lower(column2)");
        TextField predicate = new TextField();
        predicate.setPromptText("Без слова WHERE, например column1 IS NOT NULL");
        CheckBox unique = new CheckBox("UNIQUE");

        VBox form = new VBox(12, field("Имя индекса", name),
            field("Столбцы и выражения через запятую", terms),
            field("Условие WHERE (необязательно)", predicate), unique);
        form.setPrefWidth(480);
        form.setPadding(new Insets(10));
        var pane = dialog.getDialogPane();
        pane.setContent(form);

        ButtonType next = new ButtonType("Предпросмотр", ButtonBar.ButtonData.OK_DONE);
        pane.getButtonTypes().addAll(next, ButtonType.CANCEL);
        pane.lookupButton(next).disableProperty().bind(Bindings.createBooleanBinding(
            () -> name.getText().isBlank() || terms.getText().isBlank(),
            name.textProperty(), terms.textProperty()));
        dialog.setResultConverter(button -> {
            if (!next.equals(button)) {
                return null;
            }
            String condition = predicate.getText().strip();
            return new Index(name.getText().strip(), terms.getText().strip(), unique.isSelected(),
                condition.isEmpty() ? null : condition, null);
        });
        return dialog.showAndWait();
    }

    private static VBox field(String title, TextField input) {
        var label = new Label(title);
        label.setLabelFor(input);
        return new VBox(4, label, input);
    }
}
