package org.databasebrowser.io.cache;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import org.databasebrowser.core.domain.error.FileAccessException;
import org.databasebrowser.core.domain.sql.Row;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.port.ResultStorage;

public final class TemporaryResultStorage implements ResultStorage {
    private final Map<Integer, Long> offsets = new HashMap<>();
    private final FileChannel file;
    private final DataOutputStream out;
    private final DataInputStream in;

    public TemporaryResultStorage() {
        try {
            var path = Files.createTempFile("db-result-", ".tmp");
            try {
                file = FileChannel.open(path, StandardOpenOption.READ, StandardOpenOption.WRITE,
                    StandardOpenOption.DELETE_ON_CLOSE);
            } catch (IOException e) {
                Files.deleteIfExists(path);
                throw e;
            }
            out = new DataOutputStream(new java.io.BufferedOutputStream(Channels.newOutputStream(file)));
            in = new DataInputStream(Channels.newInputStream(file));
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
        try {
            long start = file.size();
            file.position(start);
            out.writeBoolean(page.complete());
            out.writeInt(page.rows().size());
            for (var row : page.rows()) {
                var values = row.values();
                out.writeInt(values.size());
                for (var value : values) {
                    writeValue(value);
                }
            }
            out.flush();
            offsets.put(index, start);
        } catch (IOException e) {
            throw new FileAccessException("Не удалось сохранить страницу результата на диск");
        }
    }

    private void writeValue(Object value) throws IOException {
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
        try {
            file.position(offsets.get(index));
            boolean complete = in.readBoolean();
            var rows = new ArrayList<Row>();
            for (int n = in.readInt(); n > 0; n--) {
                var values = new ArrayList<Object>();
                for (int i = in.readInt(); i > 0; i--) {
                    values.add(readValue());
                }
                rows.add(new Row(values));
            }
            return new SqlBatch(rows, complete);
        } catch (IOException e) {
            throw new FileAccessException("Не удалось прочитать страницу результата с диска");
        }
    }

    private Object readValue() throws IOException {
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

    @Override
    public void close() {
        try {
            file.close();
        } catch (IOException e) {
            throw new FileAccessException("Не удалось закрыть временный файл результата");
        }
    }
}
