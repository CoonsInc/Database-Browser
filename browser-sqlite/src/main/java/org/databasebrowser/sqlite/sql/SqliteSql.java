package org.databasebrowser.sqlite.sql;

import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.SqlExecutionException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import java.util.ArrayList;
import java.util.List;

/** Проверяет границу команды. Синтаксис SQL разбирает SQLite. */
public final class SqliteSql {
    private final String sql;
    private int offset;

    private SqliteSql(String sql) {
        this.sql = sql;
    }

    /** Проверяет одну команду и определяет, сообщает ли она число изменённых строк. */
    public static boolean validateSingleStatement(String sql) {
        var tokens = checkedTokens(sql);
        int start = nextStatement(tokens, 0);
        int end = statementEnd(tokens, start);
        if (nextStatement(tokens, end) != tokens.size()) {
            throw new InvalidInputException("SQLite accepts one SQL statement at a time");
        }
        rejectManualTransaction(tokens.get(start));
        return changesRows(tokens, start, end);
    }

    private static List<SqliteToken> checkedTokens(String sql) {
        if (sql == null || sql.indexOf('\0') >= 0) {
            throw new InvalidInputException("SQL text is missing or contains a NUL character");
        }
        var tokens = tokens(sql);
        if (nextStatement(tokens, 0) == tokens.size()) {
            throw new InvalidInputException("SQL statement is required");
        }
        return tokens;
    }

    private static int nextStatement(List<SqliteToken> tokens, int start) {
        while (is(tokens, start, ";")) {
            start++;
        }
        return start;
    }

    private static int statementEnd(List<SqliteToken> tokens, int start) {
        boolean trigger = isTrigger(tokens, start);
        for (int i = start; i < tokens.size(); i++) {
            // CREATE TRIGGER может содержать точки с запятой до завершающего END.
            if (is(tokens, i, ";") && (!trigger
                || is(tokens, i - 2, ";") && is(tokens, i - 1, "END"))) {
                return i;
            }
        }
        return tokens.size();
    }

    private static void rejectManualTransaction(SqliteToken first) {
        if (first.is("BEGIN") || first.is("COMMIT") || first.is("END") || first.is("ROLLBACK")
            || first.is("SAVEPOINT") || first.is("RELEASE")) {
            throw new UnsupportedFeatureException("SQLite manual transactions are not supported");
        }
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

    private static boolean isTrigger(List<SqliteToken> tokens, int start) {
        int command = start;
        if (is(tokens, command, "EXPLAIN")) {
            command++;
            if (is(tokens, command, "QUERY") && is(tokens, command + 1, "PLAN")) {
                command += 2;
            }
        }
        if (!is(tokens, command, "CREATE")) {
            return false;
        }

        int kind = command + 1;
        if (is(tokens, kind, "TEMP") || is(tokens, kind, "TEMPORARY")) {
            kind++;
        }
        return is(tokens, kind, "TRIGGER");
    }

    private static boolean changesRows(List<SqliteToken> tokens, int start, int end) {
        SqliteToken first = tokens.get(start);
        if (!first.is("WITH")) {
            return isWrite(first);
        }

        int depth = 0;
        for (int i = start + 1; i < end - 1; i++) {
            SqliteToken token = tokens.get(i);
            if (token.is("(")) {
                depth++;
            } else if (token.is(")") && --depth == 0) {
                SqliteToken next = tokens.get(i + 1);
                if (isWrite(next) || next.is("SELECT") || next.is("VALUES")) {
                    return isWrite(next);
                }
            }
        }
        return false;
    }

    private static boolean isWrite(SqliteToken token) {
        return token.is("INSERT") || token.is("UPDATE") || token.is("DELETE") || token.is("REPLACE");
    }

    public static boolean is(List<SqliteToken> tokens, int index, String text) {
        return index >= 0 && index < tokens.size() && tokens.get(index).is(text);
    }

    public static List<SqliteToken> tokens(String sql) {
        return new SqliteSql(sql).readTokens();
    }

    private List<SqliteToken> readTokens() {
        List<SqliteToken> tokens = new ArrayList<>();
        skipTrivia();
        while (offset < sql.length()) {
            tokens.add(readToken());
            skipTrivia();
        }
        return tokens;
    }

    private SqliteToken readToken() {
        int start = offset;
        char first = sql.charAt(offset++);
        if (first == '\'' || first == '"' || first == '`' || first == '[') {
            readQuoted(first);
            return new SqliteToken("", start, offset);
        }
        if (first == '$' || first == ':' || first == '@' || first == '#') {
            readNamedParameter();
            return new SqliteToken("", start, offset);
        }
        if (isIdentifierChar(first)) {
            while (offset < sql.length() && isIdentifierChar(sql.charAt(offset))) {
                offset++;
            }
        }
        return new SqliteToken(sql.substring(start, offset), start, offset);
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

    private static boolean isIdentifierChar(char c) {
        return c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9'
            || c == '_' || c == '$' || c >= 0x80;
    }
}
