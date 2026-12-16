package org.databasebrowser.ui.schema;

import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.stage.Window;

/** Подтверждение удаления объекта. */
public final class DropConfirmDialog {
    private DropConfirmDialog() {}

    public static boolean confirm(Window owner, String question) {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
        alert.initOwner(owner);
        alert.setTitle("Подтверждение удаления");
        alert.setHeaderText(question);
        var remove = new ButtonType("Удалить", ButtonBar.ButtonData.OK_DONE);
        alert.getButtonTypes().setAll(remove, ButtonType.CANCEL);
        return alert.showAndWait().filter(remove::equals).isPresent();
    }
}
