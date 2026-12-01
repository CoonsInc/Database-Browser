package org.databasebrowser.sqlite.schema.read;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.Trigger;
import org.databasebrowser.core.domain.constraints.ExpressionDetail;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.databasebrowser.sqlite.domain.SqliteConstraintKind;
import org.databasebrowser.sqlite.domain.SqliteTriggerEvent;
import org.databasebrowser.sqlite.sql.SqliteSql;
import org.databasebrowser.sqlite.sql.SqliteToken;
import org.jspecify.annotations.Nullable;

/** Читает недостающие в PRAGMA поля из определений sqlite_schema. */
final class SqliteSchemaSql {
    private final String sql;
    private final List<SqliteToken> tokens;

    SqliteSchemaSql(String sql) {
        this.sql = sql;
        tokens = SqliteSql.tokens(sql);
    }

    String indexTerms() {
        int opening = find("(", 0);
        return between(opening, closingParenthesis(opening));
    }

    List<Constraint> checks() {
        List<Constraint> checks = new ArrayList<>();
        int opening = find("(", 0);
        if (opening < 0 || !is(1, "TABLE")) {
            return checks;
        }

        for (int i = opening + 1; i < tokens.size() && !is(i, ")"); i++) {
            if (is(i, "CHECK") && is(i + 1, "(")) {
                String name = is(i - 2, "CONSTRAINT") ? identifier(i - 1) : null;
                String expression = between(i + 1, closingParenthesis(i + 1));
                checks.add(new Constraint(name, SqliteConstraintKind.CHECK,
                    (ExpressionDetail) () -> expression));
            } else if (is(i, "(")) {
                i = closingParenthesis(i);
            }
        }
        return checks;
    }

    String generatedExpression(String column) {
        int start = find("(", 0) + 1;
        while (start < tokens.size() && !is(start, ")")) {
            int end = columnEnd(start);
            if (SqliteSql.sameIdentifier(identifier(start), column)) {
                for (int i = start + 1; i < end; i++) {
                    if (is(i, "AS") && is(i + 1, "(")) {
                        return between(i + 1, closingParenthesis(i + 1));
                    }
                    if (is(i, "(")) {
                        i = closingParenthesis(i);
                    }
                }
                break;
            }
            start = end + 1;
        }
        throw new CoreException(ErrorCode.SQL, "SQLite generated column definition could not be read");
    }

    Trigger trigger(SqliteDefinition definition) {
        int timing = timingPosition();
        int event = eventPosition(timing);
        String timingName = switch (event - timing) {
            case 2 -> "INSTEAD OF";
            case 1 -> keyword(timing);
            default -> "BEFORE";
        };

        int owner = ownerPosition(event);
        List<String> columns = new ArrayList<>();
        if (is(event + 1, "OF")) {
            for (int position = event + 2; position < owner - 1; position += 2) {
                columns.add(identifier(position));
            }
        }

        int clause = owner + (is(owner + 1, ".") ? 3 : 1);
        if (is(clause, "FOR") && is(clause + 1, "EACH") && is(clause + 2, "ROW")) {
            clause += 3;
        }
        boolean hasWhen = is(clause, "WHEN");
        int begin = hasWhen ? triggerBegin(clause + 1) : clause;
        String condition = hasWhen ? between(clause, begin) : null;
        int end = tokens.size() - 1;
        while (is(end, ";")) {
            end--;
        }
        return new Trigger(definition.name(), definition.namespace(), () -> timingName,
            new SqliteTriggerEvent(keyword(event), columns), condition, between(begin, end), definition.sql());
    }

    @Nullable String triggerOwnerNamespace() {
        int owner = ownerPosition(eventPosition(timingPosition()));
        return is(owner + 1, ".") ? identifier(owner) : null;
    }

    private int timingPosition() {
        int name = find("TRIGGER", 0) + 1;
        if (is(name, "IF") && is(name + 1, "NOT")) {
            name += 3;
        }
        return name + (is(name + 1, ".") ? 3 : 1);
    }

    private int eventPosition(int timing) {
        if (is(timing, "INSTEAD")) {
            return timing + 2;
        }
        return is(timing, "BEFORE") || is(timing, "AFTER") ? timing + 1 : timing;
    }

    private int ownerPosition(int event) {
        int on = event + 1;
        if (is(on, "OF")) {
            on += 2;
            while (is(on, ",")) {
                on += 2;
            }
        }
        return on + 1;
    }

    private int triggerBegin(int start) {
        for (int i = start; i < tokens.size(); i++) {
            if (is(i, "(")) {
                i = closingParenthesis(i);
            } else if (is(i, "BEGIN") && (is(i + 1, "SELECT") || is(i + 1, "INSERT")
                || is(i + 1, "UPDATE") || is(i + 1, "DELETE") || is(i + 1, "REPLACE")
                || is(i + 1, "WITH"))) {
                return i;
            }
        }
        throw new CoreException(ErrorCode.SQL, "SQLite trigger body could not be read");
    }

    private int columnEnd(int start) {
        int i = start;
        while (i < tokens.size() && !is(i, ",") && !is(i, ")")) {
            i = is(i, "(") ? closingParenthesis(i) + 1 : i + 1;
        }
        return i;
    }

    private int closingParenthesis(int opening) {
        int depth = 1;
        for (int i = opening + 1; i < tokens.size(); i++) {
            if (is(i, "(")) {
                depth++;
            } else if (is(i, ")") && --depth == 0) {
                return i;
            }
        }
        throw new CoreException(ErrorCode.SQL, "SQLite schema expression could not be read");
    }

    private int find(String text, int start) {
        for (int i = start; i < tokens.size(); i++) {
            if (is(i, text)) {
                return i;
            }
        }
        return -1;
    }

    private boolean is(int position, String text) {
        return SqliteSql.is(tokens, position, text);
    }

    private String between(int opening, int closing) {
        return sql.substring(tokens.get(opening).end(), tokens.get(closing).start()).strip();
    }

    private String keyword(int position) {
        return tokens.get(position).text().toUpperCase(Locale.ROOT);
    }

    private String identifier(int position) {
        SqliteToken token = tokens.get(position);
        char quote = sql.charAt(token.start());
        if (quote == '[') {
            return sql.substring(token.start() + 1, token.end() - 1);
        }
        if (quote == '"' || quote == '\'' || quote == '`') {
            return sql.substring(token.start() + 1, token.end() - 1)
                .replace(String.valueOf(quote).repeat(2), String.valueOf(quote));
        }
        return sql.substring(token.start(), token.end());
    }
}
