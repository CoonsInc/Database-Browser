package org.databasebrowser.core.domain.schema;

import java.util.List;
import java.util.Optional;

/** Объявленный тип колонки или явное отсутствие объявления. */
public record DataType(String name, List<String> parameters, Optional<String> originalDeclaration,
    boolean known, boolean declared) {
    public DataType(String name, List<String> parameters, Optional<String> originalDeclaration,
        boolean known) {
        this(name, parameters, originalDeclaration, known, true);
    }

    public DataType {
        parameters = List.copyOf(parameters);
        if (!declared && (!"".equals(name) || !parameters.isEmpty()
            || !Optional.empty().equals(originalDeclaration) || known)) {
            throw new IllegalArgumentException("An undeclared type cannot carry type information");
        }
    }

    public static DataType undeclared() {
        return new DataType("", List.of(), Optional.empty(), false, false);
    }
}
