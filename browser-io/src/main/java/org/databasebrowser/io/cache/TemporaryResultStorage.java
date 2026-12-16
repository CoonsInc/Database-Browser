package org.databasebrowser.io.cache;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import org.databasebrowser.core.domain.error.FileAccessException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.sql.Row;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.port.ResultStorage;

public final class TemporaryResultStorage implements ResultStorage {
    private final Map<Integer, Long> offsets = new HashMap<>();
    // Отмена закрывает только поток текущей операции, остальные страницы остаются доступны.
    private final Path path;

    public TemporaryResultStorage() {
        try {
            path = Files.createTempFile("db-result-", ".tmp");
        } catch (IOException e) {
            throw new FileAccessException("Не удалось создать временный файл результата");
        }
    }

    @Override
    public boolean contains(int index) {
        return offsets.containsKey(index);
    }

    @Override
    public void write(int index, SqlBatch page) {
        // Курсор уже продвинулся. Завершаем запись страницы даже при отмене экспорта.
        try {
            long start = Files.size(path);
            try (var out = new DataOutputStream(new BufferedOutputStream(
                    new FileOutputStream(path.toFile(), true)))) {
                out.writeBoolean(page.complete());
                out.writeInt(page.rows().size());
                for (var row : page.rows()) {
                    var values = row.values();
                    out.writeInt(values.size());
                    for (var value : values) {
                        writeValue(out, value);
                    }
                }
            }
            offsets.put(index, start);
        } catch (IOException e) {
            throw new FileAccessException("Не удалось сохранить страницу результата на диск");
        }
    }

    private static void writeValue(DataOutputStream out, Object value) throws IOException {
        if (value == null) {
            out.writeByte(0);
        } else if (value instanceof byte[] data) {
            out.writeByte(1);
            out.writeInt(data.length);
            out.write(data);
        } else if (value instanceof String || value instanceof BigDecimal) {
            out.writeByte(value instanceof String ? 2 : 3);
            byte[] data = value.toString().getBytes(StandardCharsets.UTF_8);
            out.writeInt(data.length);
            out.write(data);
        } else {
            throw new IOException("Неизвестный тип значения");
        }
    }

    @Override
    public SqlBatch read(int index) {
        checkCancelled();
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            in.skipNBytes(offsets.get(index));
            boolean complete = in.readBoolean();
            var rows = new ArrayList<Row>();
            for (int n = in.readInt(); n > 0; n--) {
                checkCancelled();
                var values = new ArrayList<Object>();
                for (int i = in.readInt(); i > 0; i--) {
                    values.add(readValue(in));
                }
                rows.add(new Row(values));
            }
            return new SqlBatch(rows, complete);
        } catch (IOException e) {
            checkCancelled();
            throw new FileAccessException("Не удалось прочитать страницу результата с диска");
        }
    }

    private static Object readValue(DataInputStream in) throws IOException {
        int tag = in.readUnsignedByte();
        if (tag == 0) {
            return null;
        }
        byte[] data = new byte[in.readInt()];
        in.readFully(data);
        return switch (tag) {
            case 1 -> data;
            case 2 -> new String(data, StandardCharsets.UTF_8);
            case 3 -> new BigDecimal(new String(data, StandardCharsets.UTF_8));
            default -> throw new IOException("Неизвестный тип значения");
        };
    }

    private static void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) {
            throw new OperationCancelledException("Операция отменена");
        }
    }

    @Override
    public void close() {
        try {
            Files.deleteIfExists(path);
            offsets.clear();
        } catch (IOException e) {
            throw new FileAccessException("Не удалось удалить временный файл результата");
        }
    }
}
