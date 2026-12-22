package org.databasebrowser.sqlite.sql;

import static org.databasebrowser.sqlite.sql.SqliteTokenizer.Token.is;

import java.util.ArrayList;
import java.util.List;

import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.sqlite.sql.SqliteTokenizer.Token;

/** Проверяет границы команд. Синтаксис SQL разбирает SQLite. */
public final class SqliteStatements {

    public enum Kind { READ, WRITE, DDL, OTHER }

    public record Command(String sql, Kind kind) {
        public boolean writesRows() {
            return kind == Kind.WRITE;
        }

        public void validateManual(boolean allowDdl) {
            if (kind == Kind.DDL && !allowDdl) {
                throw new UnsupportedFeatureException("Выполните изменение схемы отдельно после завершения транзакции");
            }
            if (kind == Kind.OTHER) {
                throw new UnsupportedFeatureException("Эта команда недоступна в ручном режиме");
            }
        }
    }

    private final String sql;
    private final List<Token> tokens;
    private final int start;
    private final int end;

    public SqliteStatements(String sql) {
        if (sql == null || sql.indexOf('\0') >= 0) {
            throw new InvalidInputException("SQL text is missing or contains a NUL character");
        }

        this.sql = sql;
        tokens = SqliteTokenizer.tokens(sql);
        start = nextStatement(tokens, 0);

        if (start == tokens.size()) {
            throw new InvalidInputException("SQL statement is required");
        }

        end = statementEnd(tokens, start);
    }

    public boolean isScript() {
        return nextStatement(tokens, end) < tokens.size();
    }

    public void validateSingleStatement() {
        if (isScript()) {
            throw new InvalidInputException("SQLite accepts one SQL statement at a time");
        }

        rejectManualTransaction(tokens.get(start));
    }

    public Command single() {
        validateSingleStatement();

        return new Command(sql, kind(tokens.subList(start, end)));
    }

    /** Проверяем весь скрипт до открытия транзакции. */
    public List<Command> script() {
        List<Command> commands = new ArrayList<>();
        int first = start;
        int limit = end;

        while (first < tokens.size()) {
            var statement = tokens.subList(first, limit);
            validateScriptStatement(statement);
            String text = sql.substring(statement.getFirst().start(), statement.getLast().end());
            commands.add(new Command(text, kind(statement)));
            first = nextStatement(tokens, limit);

            if (first < tokens.size()) {
                limit = statementEnd(tokens, first);
            }
        }

        return List.copyOf(commands);
    }

    public String singleSelect() {
        var statement = tokens.subList(start, end);
        if (isScript() || !mainCommand(statement).is("SELECT")) {
            throw new UnsupportedFeatureException("Для подсчёта строк нужен один SELECT");
        }
        return sql.substring(statement.getFirst().start(), statement.getLast().end());
    }

    public boolean changesAttachments() {
        return is(tokens, start, "ATTACH") || is(tokens, start, "DETACH");
    }

    public boolean isBusyTimeoutPragma() {
        int name = is(tokens, start + 2, ".") ? start + 3 : start + 1;

        return is(tokens, start, "PRAGMA") && name < end
            && SqliteIdentifiers.sameIdentifier(SqliteIdentifiers.identifier(sql, tokens.get(name)), "busy_timeout");
    }

    public String estimatedPlanSql() {
        validateSingleStatement();
        Token first = tokens.get(start);

        if (!first.is("SELECT") && !first.is("VALUES") && !first.is("WITH") && !first.isWrite()) {
            throw new UnsupportedFeatureException("SQLite can explain a SELECT or data change");
        }

        return "EXPLAIN QUERY PLAN " + sql.substring(first.start());
    }

    private static void validateScriptStatement(List<Token> tokens) {
        rejectManualTransaction(tokens.getFirst());

        // Эти команды могут менять состояние подключения вне транзакции.
        int commandIndex = commandStart(tokens, 0);

        if (commandIndex >= tokens.size()) {
            throw new InvalidInputException("После EXPLAIN нужна команда SQL");
        }

        var command = tokens.get(commandIndex);

        if (command.is("PRAGMA") || command.is("ATTACH") || command.is("DETACH") || command.is("VACUUM")) {
            throw new UnsupportedFeatureException("Выполните эту команду отдельно от скрипта");
        }
    }

    private static int nextStatement(List<Token> tokens, int start) {
        while (is(tokens, start, ";")) {
            start++;
        }

        return start;
    }

    private static int statementEnd(List<Token> tokens, int start) {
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

    private static void rejectManualTransaction(Token first) {
        if (first.is("BEGIN") || first.is("COMMIT") || first.is("END") || first.is("ROLLBACK")
            || first.is("SAVEPOINT") || first.is("RELEASE")) {
            throw new UnsupportedFeatureException("Управляйте транзакцией через панель приложения");
        }
    }

    private static int commandStart(List<Token> tokens, int start) {
        int command = start;

        if (is(tokens, command, "EXPLAIN")) {
            command++;

            if (is(tokens, command, "QUERY") && is(tokens, command + 1, "PLAN")) {
                command += 2;
            }
        }

        return command;
    }

    private static boolean isTrigger(List<Token> tokens, int start) {
        int command = commandStart(tokens, start);

        if (!is(tokens, command, "CREATE")) {
            return false;
        }

        int kind = command + 1;

        if (is(tokens, kind, "TEMP") || is(tokens, kind, "TEMPORARY")) {
            kind++;
        }

        return is(tokens, kind, "TRIGGER");
    }

    private static Kind kind(List<Token> tokens) {
        var command = mainCommand(tokens);
        if (command.isWrite()) return Kind.WRITE;
        if (command.is("SELECT") || command.is("VALUES") || command.is("EXPLAIN")) return Kind.READ;
        if (command.is("CREATE") || command.is("ALTER") || command.is("DROP")) return Kind.DDL;
        return Kind.OTHER;
    }

    private static Token mainCommand(List<Token> tokens) {
        Token first = tokens.getFirst();

        if (!first.is("WITH")) {
            return first;
        }

        int depth = 0;

        for (int i = 1; i < tokens.size() - 1; i++) {
            Token token = tokens.get(i);

            if (token.is("(")) {
                depth++;
            } else if (token.is(")") && --depth == 0) {
                Token next = tokens.get(i + 1);

                if (next.isWrite() || next.is("SELECT") || next.is("VALUES")) {
                    return next;
                }
            }
        }

        return first;
    }
}
