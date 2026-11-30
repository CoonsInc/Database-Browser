package org.databasebrowser.core.domain.sql.value;

public sealed interface SqlValue permits NullValue, TextValue, NumberValue, BinaryValue,
    BooleanValue, DateValue, TimeValue, TimestampValue, OffsetTimestampValue {}
