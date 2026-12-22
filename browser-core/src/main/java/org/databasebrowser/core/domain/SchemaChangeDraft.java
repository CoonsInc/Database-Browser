package org.databasebrowser.core.domain;

import java.util.List;
import java.util.Objects;
import org.databasebrowser.core.domain.error.CoreException;
import org.jspecify.annotations.Nullable;

public record SchemaChangeDraft(String ddl, List<String> warnings, List<String> errors, Object revision,
    @Nullable Verification verification, @Nullable CoreException failure) {
    /** Неизменяемые данные адаптера для проверки результата до фиксации транзакции. */
    public interface Verification {}

    public SchemaChangeDraft(String ddl, List<String> warnings, List<String> errors, Object revision) {
        this(ddl, warnings, errors, revision, null);
    }

    public SchemaChangeDraft(String ddl, List<String> warnings, List<String> errors, Object revision,
        @Nullable Verification verification) {
        this(ddl, warnings, errors, revision, verification, null);
    }

    public SchemaChangeDraft {
        Objects.requireNonNull(ddl);
        Objects.requireNonNull(revision);
        warnings = List.copyOf(warnings);
        errors = List.copyOf(errors);
    }

    public boolean blocked() {
        return !errors.isEmpty();
    }
}
