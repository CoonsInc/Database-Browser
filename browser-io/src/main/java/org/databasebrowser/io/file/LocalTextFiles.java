package org.databasebrowser.io.file;

import java.io.IOException;
import java.nio.file.Path;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.databasebrowser.core.port.TextFilePort;

public final class LocalTextFiles implements TextFilePort {
    @Override
    public void writeText(Path target, String text) {
        try (var file = new StagedFile(target)) {
            try (var writer = file.writer()) {
                writer.write(text);
            }
            file.publish();
        } catch (IOException | SecurityException e) {
            throw new CoreException(ErrorCode.IO, "Не удалось записать DDL");
        }
    }
}
