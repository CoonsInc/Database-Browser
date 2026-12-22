package org.databasebrowser.ui.query;

import javafx.geometry.Insets;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/** Подтверждение CSV-экспорта: не больше DEFAULT_LIMIT строк. */
public final class CsvExportDialog {
    public static final int DEFAULT_LIMIT = 10_000;
    public static final String DEFAULT_LIMIT_TEXT = formatNumber(DEFAULT_LIMIT);

    private CsvExportDialog() {}

    /** Возвращает true, если пользователь подтвердил экспорт первых DEFAULT_LIMIT строк. */
    public static boolean confirm(Window owner) {
        Dialog<Boolean> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle("Экспорт CSV");

        Label message = new Label("Результат большой. Будут экспортированы только первые "
            + DEFAULT_LIMIT_TEXT + " строк.");
        message.setWrapText(true);
        VBox content = new VBox(message);
        content.setPadding(new Insets(14));
        content.setPrefWidth(420);
        dialog.getDialogPane().setContent(content);

        ButtonType export = new ButtonType("Экспорт", ButtonBar.ButtonData.OK_DONE);
        ButtonType cancel = new ButtonType("Отмена", ButtonBar.ButtonData.CANCEL_CLOSE);
        dialog.getDialogPane().getButtonTypes().addAll(export, cancel);
        dialog.setResultConverter(button -> export.equals(button));
        return dialog.showAndWait().orElse(false);
    }

    public static String formatNumber(long value) {
        String digits = Long.toString(value);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0 && (digits.length() - i) % 3 == 0) {
                out.append(' ');
            }
            out.append(digits.charAt(i));
        }
        return out.toString();
    }
}
