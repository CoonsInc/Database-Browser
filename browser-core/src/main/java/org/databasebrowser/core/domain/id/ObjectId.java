package org.databasebrowser.core.domain.id;

import java.util.Objects;

public record ObjectId(SessionId session, String value) {
    public ObjectId {
        Objects.requireNonNull(session);
        Objects.requireNonNull(value);
    }
}
