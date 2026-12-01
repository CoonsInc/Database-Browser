package org.databasebrowser.io.file;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.ErrorCode;

/** Публикует результат только после закрытия писателя. */
public final class StagedFile implements AutoCloseable {
    private final Path target;
    private final Path temporary;

    public StagedFile(Path target) throws IOException {
        this.target = target.toAbsolutePath().normalize();
        Path directory = this.target.getParent();
        if (directory == null) {
            throw new CoreException(ErrorCode.IO, "Назначение экспорта должно быть файлом");
        }
        temporary = Files.createTempFile(directory, ".database-browser-", ".tmp");
    }

    public BufferedWriter writer() throws IOException {
        return Files.newBufferedWriter(temporary);
    }

    public BufferedWriter writer(Charset charset) throws IOException {
        return Files.newBufferedWriter(temporary, charset);
    }

    public void publish() throws IOException {
        try {
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    @Override
    public void close() {
        try {
            Files.deleteIfExists(temporary);
        } catch (IOException | SecurityException e) {
            throw new CoreException(ErrorCode.IO, "Не удалось удалить временный файл экспорта");
        }
    }
}
