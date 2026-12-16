package org.databasebrowser.ui.schema;

import java.util.List;
import java.util.Optional;
import javafx.beans.binding.Bindings;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import org.databasebrowser.core.domain.Index;

/** Новый индекс: имя, упорядоченный набор столбцов либо выражение, UNIQUE. */
public final class CreateIndexDialog {
    private CreateIndexDialog() {}

    public static Optional<Index> show(Window owner, List<String> columnNames, String table) {
        Dialog<Index> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle("Создать индекс — " + table);

        TextField name = new TextField();
        name.setPromptText("Имя индекса");
        ChoiceBox<String> mode = new ChoiceBox<>(FXCollections.observableArrayList("По колонкам", "Выражение"));
        mode.getSelectionModel().selectFirst();

        ListView<String> chosen = new ListView<>();
        chosen.setPrefHeight(140);
        chosen.setPrefWidth(240);
        ComboBox<String> pick = new ComboBox<>(FXCollections.observableArrayList(columnNames));
        pick.setPromptText("Столбец");
        pick.setPrefWidth(180);
        Button add = new Button("Добавить");
        add.disableProperty().bind(pick.valueProperty().isNull());
        add.setOnAction(event -> {
            chosen.getItems().add(pick.getValue());
            pick.setValue(null);
        });
        var selection = chosen.getSelectionModel();
        Button up = new Button("Выше");
        up.disableProperty().bind(Bindings.createBooleanBinding(
            () -> selection.getSelectedIndex() <= 0, selection.selectedIndexProperty()));
        up.setOnAction(event -> {
            int index = selection.getSelectedIndex();
            chosen.getItems().add(index - 1, chosen.getItems().remove(index));
            selection.select(index - 1);
        });
        Button down = new Button("Ниже");
        down.disableProperty().bind(Bindings.createBooleanBinding(
            () -> selection.getSelectedIndex() < 0 || selection.getSelectedIndex() >= chosen.getItems().size() - 1,
            selection.selectedIndexProperty(), chosen.getItems()));
        down.setOnAction(event -> {
            int index = selection.getSelectedIndex();
            chosen.getItems().add(index + 1, chosen.getItems().remove(index));
            selection.select(index + 1);
        });
        Button remove = new Button("Убрать");
        remove.disableProperty().bind(Bindings.createBooleanBinding(
            () -> selection.getSelectedIndex() < 0, selection.selectedIndexProperty()));
        remove.setOnAction(event -> chosen.getItems().remove(selection.getSelectedIndex()));
        HBox columnsSide = new HBox(8, pick, add, chosen, new VBox(8, up, down, remove));

        TextField expression = new TextField();
        expression.setPromptText("Выражение, например lower(email)");
        CheckBox unique = new CheckBox("UNIQUE");

        Label error = new Label();
        error.setWrapText(true);
        error.visibleProperty().bind(error.textProperty().isNotEmpty());
        error.managedProperty().bind(error.visibleProperty());

        mode.valueProperty().addListener((observable, oldValue, value) -> {
            boolean byColumns = "По колонкам".equals(value);
            shown(columnsSide, byColumns);
            shown(expression, !byColumns);
        });

        VBox form = new VBox(10, name, mode, columnsSide, expression, unique, error);
        form.setPrefWidth(560);
        form.setPadding(new Insets(10));
        var pane = dialog.getDialogPane();
        pane.setContent(form);

        ButtonType next = new ButtonType("Предпросмотр", ButtonBar.ButtonData.OK_DONE);
        pane.getButtonTypes().addAll(next, ButtonType.CANCEL);
        dialog.setResultConverter(button -> {
            if (!next.equals(button)) {
                return null;
            }
            String terms = "По колонкам".equals(mode.getValue())
                ? String.join(", ", chosen.getItems()) : expression.getText().strip();
            return new Index(name.getText().strip(), terms, unique.isSelected(), null, null);
        });
        pane.lookupButton(next).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            boolean byColumns = "По колонкам".equals(mode.getValue());
            if (name.getText().isBlank()) {
                error.setText("Укажите имя индекса.");
                event.consume();
            } else if (byColumns && chosen.getItems().isEmpty()) {
                error.setText("Добавьте хотя бы один столбец.");
                event.consume();
            } else if (!byColumns && expression.getText().isBlank()) {
                error.setText("Укажите выражение индекса.");
                event.consume();
            }
        });
        return dialog.showAndWait();
    }

    private static void shown(Node node, boolean visible) {
        node.setVisible(visible);
        node.setManaged(visible);
    }
}
