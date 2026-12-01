package org.databasebrowser.core.domain;

import java.util.Objects;

/** Имя типа в диалекте адаптера. Пустое имя означает отсутствие объявления. */
public record DataType(String name) {
    public DataType {
        Objects.requireNonNull(name, "name");
    }
}
