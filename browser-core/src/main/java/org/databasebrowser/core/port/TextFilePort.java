package org.databasebrowser.core.port;

import java.nio.file.Path;

public interface TextFilePort {
    void writeText(Path target, String text);
}
