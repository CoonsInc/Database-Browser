package org.databasebrowser.ui.schema;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.columns.DefaultValue;

/** Общие правила форм столбцов: сборка Column и простая проверка имени. Остальное проверяет core. */
final class ColumnForm {
    private ColumnForm() {}

    static Column column(ColumnInput input, String defaultValue) {
        var column = input.column();
        return defaultValue.isBlank() ? column
            : new Column(column.name(), column.type(), column.nullable(), new DefaultValue(defaultValue.strip()));
    }

    /** @return true, если имя пригодно; иначе пишет сообщение об ошибке. */
    static boolean checkName(String name, Consumer<String> error, List<String> existingLowerCaseNames) {
        if (name == null || name.isBlank()) {
            error.accept("Укажите имя столбца.");
            return false;
        }
        if (existingLowerCaseNames.contains(name.strip().toLowerCase(Locale.ROOT))) {
            error.accept("Столбец с таким именем уже есть.");
            return false;
        }
        return true;
    }
}
