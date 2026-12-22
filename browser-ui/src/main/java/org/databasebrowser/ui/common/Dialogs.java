package org.databasebrowser.ui.common;

import java.io.File;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.TextArea;
import javafx.scene.control.TitledPane;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import javafx.util.StringConverter;

public final class Dialogs {
    private Dialogs() {}

    public static void error(Window owner, String header, String details) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.initOwner(owner);
        alert.setTitle("Ошибка");
        alert.setHeaderText(header);
        TextArea body = new TextArea(details);
        body.setEditable(false);
        body.setWrapText(true);
        body.setPrefSize(520, 140);
        TitledPane expandable = new TitledPane("Подробности", body);
        expandable.setExpanded(true);
        alert.getDialogPane().setContent(expandable);
        alert.setResizable(true);
        alert.showAndWait();
    }

    public static void info(Window owner, String title, String message) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.initOwner(owner);
        alert.setTitle(title);
        alert.setHeaderText(message);
        alert.showAndWait();
    }

    public static boolean preview(Window owner, String title, String message, String text, ButtonType action) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle(title);
        dialog.setHeaderText(message.isBlank() ? null : message);
        dialog.setResizable(true);

        TextArea content = new TextArea(text);
        content.setEditable(false);
        content.setPrefSize(660, 360);
        content.getStyleClass().add("sql-text");
        dialog.getDialogPane().setContent(content);

        dialog.getDialogPane().getButtonTypes().add(action);
        if (action != ButtonType.OK) {
            dialog.getDialogPane().getButtonTypes().add(ButtonType.CANCEL);
        }
        return dialog.showAndWait().filter(action::equals).isPresent();
    }

    public static Optional<File> saveFile(Window owner, String title, String name, String extension) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(title);
        chooser.setInitialFileName(name);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(
            extension.toUpperCase(Locale.ROOT), "*." + extension));
        return Optional.ofNullable(chooser.showSaveDialog(owner));
    }

    public static <T> StringConverter<T> labels(Function<T, String> label) {
        return new StringConverter<>() {
            @Override
            public String toString(T value) {
                return value == null ? "" : label.apply(value);
            }

            @Override
            public T fromString(String value) {
                throw new UnsupportedOperationException();
            }
        };
    }
}
