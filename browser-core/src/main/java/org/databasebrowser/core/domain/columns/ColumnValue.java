package org.databasebrowser.core.domain.columns;

public sealed interface ColumnValue permits DefaultValue, GeneratedValue {
    String expression();
}
