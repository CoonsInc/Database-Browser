package org.databasebrowser.sqlite.sql;

public record SqliteToken(String text, int start, int end) {
    public boolean is(String expected) {
        return SqliteSql.sameIdentifier(text, expected);
    }
}
