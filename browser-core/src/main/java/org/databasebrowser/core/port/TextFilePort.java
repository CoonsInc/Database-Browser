package org.databasebrowser.core.port;

import org.databasebrowser.core.domain.export.Target;
import org.databasebrowser.core.domain.export.TextOptions;

public interface TextFilePort {
    void writeText(Target target, String text, TextOptions options);
}
