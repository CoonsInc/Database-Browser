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
import org.databasebrowser.core.domain.connections.ConnectionParam;
import org.databasebrowser.core.domain.connections.ConnectionParamType;
import org.databasebrowser.core.domain.connections.ConnectionValue;

public final class ConnectionDialog {
    private ConnectionDialog() {}

    public static Optional<ConnectionForm> show(Window owner, Map<String, List<ConnectionParam>> parameters) {
        Dialog<ConnectionForm> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle("Подключение к базе");

        var adapters = new ChoiceBox<>(FXCollections.observableArrayList(parameters.keySet()));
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
                for (ConnectionParam parameter : parameters.getOrDefault(selected, List.of())) {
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
            String displayName = name.getText().isBlank()
                ? databaseName(adapter, values, parameters) : name.getText();
            return new ConnectionForm(adapter, displayName, List.copyOf(values));
        });
        return dialog.showAndWait();
    }

    /** Имя подключения по умолчанию: файл базы (для файловых адаптеров), иначе имя адаптера. */
    private static String databaseName(String adapter, List<ConnectionValue> values,
        Map<String, List<ConnectionParam>> parameters) {
        var paths = parameters.getOrDefault(adapter, List.of()).stream()
            .filter(parameter -> parameter.type() == ConnectionParamType.PATH)
            .map(ConnectionParam::name).toList();
        return values.stream()
            .filter(value -> paths.contains(value.name()) && !value.value().isBlank())
            .map(ConnectionValue::value)
            .findFirst()
            .map(ConnectionDialog::fileName)
            .orElse(adapter);
    }

    private static String fileName(String path) {
        try {
            var file = java.nio.file.Path.of(path).getFileName();
            return file != null ? file.toString() : path;
        } catch (RuntimeException invalidPath) {
            return path;
        }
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
