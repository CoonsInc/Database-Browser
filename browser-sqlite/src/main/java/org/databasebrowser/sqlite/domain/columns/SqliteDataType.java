package org.databasebrowser.sqlite.domain.columns;

import org.databasebrowser.core.domain.DataType;

import org.jspecify.annotations.Nullable;

public enum SqliteDataType implements DataType {

    INTEGER, INT, REAL, TEXT, BLOB, NUMERIC, ANY;

    private record DeclaredType(String name) implements DataType {}

    public static boolean isStandard(String name) {
        return findStandard(name) != null;
    }

    public static DataType fromDeclaration(String name) {
        var standard = findStandard(name);

        return standard != null ? standard : new DeclaredType(name);
    }

    private static @Nullable SqliteDataType findStandard(String name) {
        for (var type : values()) {
            if (type.name().equals(name)) {
                return type;
            }
        }

        return null;
    }
}
