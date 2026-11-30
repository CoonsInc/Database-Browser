package org.databasebrowser.core.domain.sql.value;

public record BinaryValue(byte[] value) implements SqlValue {
    public BinaryValue {
        value = value.clone();
    }

    @Override
    public byte[] value() {
        return value.clone();
    }
}
