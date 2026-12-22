package org.databasebrowser.sqlite.domain.columns;

import org.databasebrowser.core.domain.columns.GeneratedMode;
import org.databasebrowser.sqlite.sql.SqliteIdentifiers;

import org.jspecify.annotations.Nullable;

public enum SqliteGeneratedMode implements GeneratedMode {

    VIRTUAL(2), STORED(3);

    private final int hiddenCode;

    SqliteGeneratedMode(int hiddenCode) {
        this.hiddenCode = hiddenCode;
    }

    @Override
    public String type() {
        return name();
    }

    /** Поле hidden из pragma_table_xinfo также кодирует обычные и скрытые столбцы. */
    public static @Nullable SqliteGeneratedMode fromHiddenCode(int code) {
        for (var mode : values()) {
            if (mode.hiddenCode == code) {
                return mode;
            }
        }

        return null;
    }

    public static boolean supports(String type) {
        for (var mode : values()) {
            if (SqliteIdentifiers.sameIdentifier(mode.type(), type)) {
                return true;
            }
        }

        return false;
    }
}
