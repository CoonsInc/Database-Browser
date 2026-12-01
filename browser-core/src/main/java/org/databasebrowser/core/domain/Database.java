package org.databasebrowser.core.domain;

import java.util.List;

public record Database(List<Schema> schemas) {
    public Database {
        schemas = List.copyOf(schemas);
    }
}
