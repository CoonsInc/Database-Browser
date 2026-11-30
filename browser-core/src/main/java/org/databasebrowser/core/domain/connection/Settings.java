package org.databasebrowser.core.domain.connection;

import java.util.Objects;
import org.databasebrowser.core.domain.id.AdapterId;

/** Данные для открытия подключения. Название и настройки скрыты в диагностике. */
public record Settings<T extends ConnectionOptions>(AdapterId adapter, String displayName, T options) {
    public Settings {
        Objects.requireNonNull(adapter);
        Objects.requireNonNull(options);
    }

    @Override
    public String toString() {
        return "Settings[adapter=" + adapter + ", displayName=<redacted>, options=<redacted>]";
    }
}
