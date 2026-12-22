package org.databasebrowser.sqlite.sql;

import org.databasebrowser.sqlite.sql.SqliteTokenizer.Token;

import org.jspecify.annotations.Nullable;

public final class SqliteIdentifiers {

    private SqliteIdentifiers() {}

    public static @Nullable String identifier(String sql, Token token) {
        char first = sql.charAt(token.start());

        if (first == '"' || first == '`' || first == '[') {
            return schemaIdentifier(sql, token);
        }

        return SqliteTokenizer.isIdentifierChar(first) ? token.text() : null;
    }

    /** В определениях схемы SQLite допускает также имена в одинарных кавычках. */
    public static String schemaIdentifier(String sql, Token token) {
        char quote = sql.charAt(token.start());

        if (quote == '[') {
            return sql.substring(token.start() + 1, token.end() - 1);
        }

        if (quote == '"' || quote == '\'' || quote == '`') {
            String name = sql.substring(token.start() + 1, token.end() - 1);

            return name.replace(String.valueOf(quote).repeat(2), String.valueOf(quote));
        }

        return sql.substring(token.start(), token.end());
    }

    /**
     * Для проверки конструктором. SQLite может прочитать неизвестное имя в двойных
     * кавычках как строку. Обратные кавычки однозначно задают идентификатор.
     * Позиции берём из токенов, сохраняя литералы, комментарии и исходный DDL.
     */
    public static String strictIdentifiers(String sql, @Nullable String onlyName) {
        if (sql.indexOf('"') < 0) return sql;
        var result = new StringBuilder();
        int from = 0;
        for (var token : SqliteTokenizer.tokens(sql)) {
            if (sql.charAt(token.start()) != '"') continue;
            String name = schemaIdentifier(sql, token);
            if (onlyName != null && !sameIdentifier(onlyName, name)) continue;
            result.append(sql, from, token.start()).append('`').append(name.replace("`", "``")).append('`');
            from = token.end();
        }
        return from == 0 ? sql : result.append(sql, from, sql.length()).toString();
    }

    public static String quoteIdentifier(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    /** SQLite сравнивает имена без учёта регистра только для ASCII. */
    public static boolean sameIdentifier(String left, String right) {
        if (left == right) {
            return true;
        }

        if (left == null || right == null || left.length() != right.length()) {
            return false;
        }

        for (int i = 0; i < left.length(); i++) {
            if (asciiLower(left.charAt(i)) != asciiLower(right.charAt(i))) {
                return false;
            }
        }

        return true;
    }

    private static char asciiLower(char c) {
        return c >= 'A' && c <= 'Z' ? (char) (c + 'a' - 'A') : c;
    }
}
