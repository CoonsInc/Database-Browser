package org.databasebrowser.ui.schema;

import java.util.List;
import javafx.collections.FXCollections;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.DataType;
import org.databasebrowser.ui.common.Dialogs;

final class ColumnInput extends HBox {
    private final TextField name = new TextField();
    private final ChoiceBox<DataType> type;
    private final CheckBox notNull = new CheckBox("NOT NULL");

    ColumnInput(List<DataType> types) {
        super(8);
        name.setPromptText("Имя столбца");
        setHgrow(name, Priority.ALWAYS);

        type = new ChoiceBox<>(FXCollections.observableArrayList(types));
        type.setConverter(Dialogs.labels(DataType::name));
        type.getSelectionModel().selectFirst();
        getChildren().addAll(name, type, notNull);
    }

    String columnName() {
        return name.getText();
    }

    Column column() {
        return new Column(columnName(), type.getValue(), !notNull.isSelected(), null);
    }

    void setName(String value) {
        name.setText(value);
    }

    void lockName() {
        name.setEditable(false);
    }

    void selectType(String typeName) {
        type.getItems().stream().filter(candidate -> candidate.name().equals(typeName))
            .findFirst().ifPresent(type::setValue);
    }

    void setNotNull(boolean value) {
        notNull.setSelected(value);
    }
}
