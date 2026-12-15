package org.databasebrowser.sqlite.schema.read;

import org.jspecify.annotations.Nullable;

record SqliteDefinition(String namespace, String kind, String name, String owner, @Nullable String sql) {
    boolean relation() {
        return kind.equals("table") || kind.equals("view");
    }
}
