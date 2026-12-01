package org.databasebrowser.ui;

import java.util.List;
import javafx.collections.FXCollections;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.DataType;

final class ColumnInput extends HBox {
    private final TextField name = new TextField();
    private final ChoiceBox<DataType> type;
    private final CheckBox notNull = new CheckBox("NOT NULL");
    private final CheckBox primaryKey = new CheckBox("PK");

    ColumnInput(List<DataType> types, boolean supportsPrimaryKey) {
        super(8);
        name.setPromptText("Имя столбца");
        setHgrow(name, Priority.ALWAYS);

        type = new ChoiceBox<>(FXCollections.observableArrayList(types));
        type.setConverter(Dialogs.labels(DataType::name));
        type.getSelectionModel().selectFirst();
        getChildren().addAll(name, type, notNull);
        if (supportsPrimaryKey) {
            getChildren().add(primaryKey);
        }
    }

    String columnName() {
        return name.getText();
    }

    Column column() {
        return new Column(columnName(), type.getValue(), !notNull.isSelected(), null);
    }

    boolean primaryKey() {
        return primaryKey.isSelected();
    }
}
