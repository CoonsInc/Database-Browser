package org.databasebrowser.ui.connection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import org.databasebrowser.core.application.services.ConnectionService;
import org.databasebrowser.core.domain.connections.ConnectionParam;
import org.databasebrowser.core.domain.connections.ConnectionParamType;
import org.databasebrowser.core.domain.connections.ConnectionValue;

public final class ConnectionDialog {
    private ConnectionDialog() {}

    public static Optional<ConnectionForm> show(Window owner, ConnectionService connections) {
        Dialog<ConnectionForm> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle("Подключение к базе");

        var adapters = new ChoiceBox<>(FXCollections.observableArrayList(connections.availableAdapters().stream()
            .sorted().toList()));
        TextField name = new TextField();
        name.setPromptText("Имя подключения");

        GridPane fields = new GridPane();
        fields.setHgap(10);
        fields.setVgap(8);
        Map<ConnectionParam, Supplier<String>> inputs = new LinkedHashMap<>();
        adapters.valueProperty().addListener((observable, old, selected) -> {
            fields.getChildren().clear();
            inputs.clear();
            if (selected != null) {
                for (ConnectionParam parameter : connections.availableParams(selected)) {
                    addField(fields, inputs, parameter, owner);
                }
            }
        });
        adapters.getSelectionModel().selectFirst();

        VBox form = new VBox(10, new Label("Адаптер"), adapters, name, fields);
        form.setPadding(new Insets(10));
        dialog.getDialogPane().setContent(form);
        ButtonType open = new ButtonType("Подключить", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(open, ButtonType.CANCEL);
        dialog.getDialogPane().lookupButton(open).disableProperty()
            .bind(adapters.valueProperty().isNull());
        dialog.setResultConverter(button -> {
            if (!open.equals(button)) {
                return null;
            }
            String adapter = adapters.getValue();
            List<ConnectionValue> values = new ArrayList<>();
            inputs.forEach((parameter, input) -> {
                String value = input.get();
                if (!value.isBlank() || parameter.type() == ConnectionParamType.STRING) {
                    values.add(new ConnectionValue(parameter.name(), value));
                }
            });
            String displayName = name.getText().isBlank() ? adapter : name.getText();
            return new ConnectionForm(adapter, displayName, List.copyOf(values));
        });
        return dialog.showAndWait();
    }

    private static void addField(GridPane grid, Map<ConnectionParam, Supplier<String>> inputs,
        ConnectionParam parameter, Window owner) {
        int row = inputs.size();
        if (parameter.type() == ConnectionParamType.BOOLEAN && !parameter.secret()) {
            var input = new CheckBox();
            grid.addRow(row, new Label(parameter.name()), input);
            inputs.put(parameter, () -> Boolean.toString(input.isSelected()));
            return;
        }

        TextField input = parameter.secret() ? new PasswordField() : new TextField();
        inputs.put(parameter, input::getText);
        if (parameter.type() == ConnectionParamType.PATH && !parameter.secret()) {
            input.setPromptText("Путь к файлу");
            Button browse = new Button("Выбрать");
            browse.setOnAction(event -> {
                var chooser = new FileChooser();
                chooser.setTitle("Открыть файл базы");
                var file = chooser.showOpenDialog(owner);
                if (file != null) {
                    input.setText(file.getAbsolutePath());
                }
            });
            HBox field = new HBox(6, input, browse);
            HBox.setHgrow(input, Priority.ALWAYS);
            grid.addRow(row, new Label(parameter.name()), field);
        } else {
            grid.addRow(row, new Label(parameter.name()), input);
        }
    }
}
