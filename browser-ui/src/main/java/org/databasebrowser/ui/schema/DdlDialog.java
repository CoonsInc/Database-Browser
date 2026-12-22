package org.databasebrowser.ui.schema;

import java.nio.file.Path;
import java.util.Map;
import java.util.function.Consumer;
import javafx.event.ActionEvent;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.TextArea;
import javafx.scene.input.Clipboard;
import javafx.scene.input.DataFormat;
import javafx.stage.Window;
import org.databasebrowser.ui.common.BackgroundTasks;
import org.databasebrowser.ui.common.Dialogs;

/** Окно исходного определения объекта схемы с копированием и сохранением в файл. */
public final class DdlDialog {
    private DdlDialog() {}

    public static void show(Window owner, BackgroundTasks tasks, Consumer<String> status,
        String kind, String objectName, String ddl, Consumer<Path> save) {
        Dialog<Void> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle("DDL · " + kind + " " + objectName);
        dialog.setResizable(true);

        TextArea content = new TextArea(ddl);
        content.setEditable(false);
        content.setPrefSize(660, 360);
        content.getStyleClass().add("sql-text");
        dialog.getDialogPane().setContent(content);

        ButtonType copy = new ButtonType("Копировать", ButtonBar.ButtonData.OTHER);
        ButtonType saveFile = new ButtonType("Сохранить в файл…", ButtonBar.ButtonData.OTHER);
        ButtonType close = new ButtonType("Закрыть", ButtonBar.ButtonData.CANCEL_CLOSE);
        dialog.getDialogPane().getButtonTypes().addAll(copy, saveFile, close);

        dialog.getDialogPane().lookupButton(copy).addEventFilter(ActionEvent.ACTION, event -> {
            Clipboard.getSystemClipboard().setContent(Map.of(DataFormat.PLAIN_TEXT, ddl));
            status.accept("DDL скопирован в буфер обмена");
            event.consume();
        });
        dialog.getDialogPane().lookupButton(saveFile).addEventFilter(ActionEvent.ACTION, event -> {
            event.consume();
            Dialogs.saveFile(owner, "Сохранить DDL", objectName + ".sql", "sql").ifPresent(file ->
                tasks.submit(() -> {
                    save.accept(file.toPath());
                    return null;
                }, ignored -> status.accept("DDL сохранён в " + file.getName())));
        });
        dialog.showAndWait();
    }
}
