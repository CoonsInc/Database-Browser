package org.databasebrowser.sqlite.sql;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.databasebrowser.core.domain.error.SqlExecutionException;

public final class SqliteTokenizer {

    public record Token(String text, int start, int end) {

        public boolean is(String expected) {
            return SqliteIdentifiers.sameIdentifier(text, expected);
        }

        public boolean isWrite() {
            return is("INSERT") || is("UPDATE") || is("DELETE") || is("REPLACE");
        }

        public static boolean is(List<Token> tokens, int index, String text) {
            return index >= 0 && index < tokens.size() && tokens.get(index).is(text);
        }
    }

    private final String sql;
    private int offset;

    private SqliteTokenizer(String sql) {
        this.sql = sql;
    }

    public static List<Token> tokens(String sql) {
        return new SqliteTokenizer(sql).readTokens();
    }

    /** Извлекает текст после ключевого слова вне кавычек и скобок. */
    public static Optional<String> afterKeyword(String sql, String keyword) {
        int depth = 0;

        for (Token token : tokens(sql)) {
            if (token.is("(")) {
                depth++;
            } else if (token.is(")")) {
                depth--;
            } else if (depth == 0 && token.is(keyword)) {
                return Optional.of(sql.substring(token.end()).strip());
            }
        }

        return Optional.empty();
    }

    private List<Token> readTokens() {
        List<Token> tokens = new ArrayList<>();
        skipTrivia();

        while (offset < sql.length()) {
            tokens.add(readToken());
            skipTrivia();
        }

        return tokens;
    }

    private Token readToken() {
        int start = offset;
        char first = sql.charAt(offset++);

        if (first == '\'' || first == '"' || first == '`' || first == '[') {
            readQuoted(first);

            return new Token("", start, offset);
        }

        if (first == '$' || first == ':' || first == '@' || first == '#') {
            readNamedParameter();

            return new Token("", start, offset);
        }

        if (isIdentifierChar(first)) {
            while (offset < sql.length() && isIdentifierChar(sql.charAt(offset))) {
                offset++;
            }
        }

        return new Token(sql.substring(start, offset), start, offset);
    }

    private void skipTrivia() {
        while (offset < sql.length()) {
            char c = sql.charAt(offset);

            if (isSpace(c) || c == '\ufeff') {
                offset++;
            } else if (sql.startsWith("--", offset)) {
                int newline = sql.indexOf('\n', offset + 2);
                offset = newline < 0 ? sql.length() : newline;
            } else if (offset + 2 < sql.length() && sql.startsWith("/*", offset)) {
                int end = sql.indexOf("*/", offset + 2);
                offset = end < 0 ? sql.length() : end + 2;
            } else {
                return;
            }
        }
    }

    private void readQuoted(char first) {
        char end = first == '[' ? ']' : first;

        while (offset < sql.length()) {
            if (sql.charAt(offset++) == end) {
                if (first != '[' && offset < sql.length() && sql.charAt(offset) == end) {
                    offset++;
                } else {
                    return;
                }
            }
        }

        throw new SqlExecutionException("SQLite SQL contains an unclosed quoted value");
    }

    private void readNamedParameter() {
        boolean hasName = false;

        while (offset < sql.length()) {
            char c = sql.charAt(offset);

            if (isIdentifierChar(c)) {
                hasName = true;
                offset++;
            } else if (sql.startsWith("::", offset)) {
                offset += 2;
            } else if (hasName && c == '(') {
                offset++;

                while (offset < sql.length() && !isSpace(sql.charAt(offset))
                    && sql.charAt(offset) != ')') {
                    offset++;
                }

                if (offset == sql.length() || sql.charAt(offset) != ')') {
                    throw new SqlExecutionException("SQLite SQL contains an invalid parameter");
                }

                offset++;

                return;
            } else {
                return;
            }
        }
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f';
    }

    static boolean isIdentifierChar(char c) {
        return c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9'
            || c == '_' || c == '$' || c >= 0x80;
    }
}
