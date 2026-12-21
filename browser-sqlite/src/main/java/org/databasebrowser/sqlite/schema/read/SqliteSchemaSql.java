package org.databasebrowser.sqlite.schema.read;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.Trigger;
import org.databasebrowser.core.domain.constraints.ColumnsDetail;
import org.databasebrowser.core.domain.constraints.ReferenceDetail;
import org.databasebrowser.core.domain.error.SqlExecutionException;
import org.databasebrowser.sqlite.domain.constraints.SqliteConstraintKind;
import org.databasebrowser.sqlite.domain.triggers.SqliteTriggerEvent;
import org.databasebrowser.sqlite.domain.triggers.SqliteTriggerTiming;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaCatalog.Definition;
import org.databasebrowser.sqlite.sql.SqliteIdentifiers;
import org.databasebrowser.sqlite.sql.SqliteTokenizer;
import org.databasebrowser.sqlite.sql.SqliteTokenizer.Token;

import org.jspecify.annotations.Nullable;

/** Читает выражения и триггеры из sqlite_schema, дополняя данные PRAGMA. */
final class SqliteSchemaSql {

    private final String sql;
    private final List<Token> tokens;

    SqliteSchemaSql(String sql) {
        this.sql = sql;
        tokens = SqliteTokenizer.tokens(sql);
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
                checks.add(new Constraint(name, SqliteConstraintKind.CHECK.withExpression(expression)));
            } else if (is(i, "(")) {
                i = closingParenthesis(i);
            }
        }

        return checks;
    }

    /** PRAGMA не возвращает имена ключей, а порядок индексов не совпадает с порядком DDL. */
    void restoreKeyNames(List<Constraint> constraints) {
        if (!is(1, "TABLE")) {
            return;
        }
        int start = find("(", 0) + 1;
        while (start > 0 && start < tokens.size() && !is(start, ")")) {
            int end = columnEnd(start);
            for (int i = start; i < end; i++) {
                if (is(i, "(")) {
                    i = closingParenthesis(i);
                } else if (is(i, "CONSTRAINT") && i + 2 < end) {
                    int kind = i + 2;
                    boolean foreign = is(kind, "FOREIGN") || is(kind, "REFERENCES");
                    if (!foreign && !is(kind, "PRIMARY") && !is(kind, "UNIQUE")) {
                        continue;
                    }
                    String type = foreign ? "FOREIGN KEY" : is(kind, "PRIMARY") ? "PRIMARY KEY" : "UNIQUE";
                    int fields = kind + (is(kind, "UNIQUE") ? 1 : 2);
                    var names = start == i ? keyFields(fields) : List.of(identifier(start));
                    int reference = start == i ? closingParenthesis(fields) + 1 : kind;
                    var matches = constraints.stream().filter(c -> c.kind().type().equals(type))
                        .filter(c -> switch (c.kind().detail()) {
                            case ColumnsDetail key -> sameNames(key.columns(), names);
                            case ReferenceDetail fk -> sameNames(fk.columns(), names)
                                && SqliteIdentifiers.sameIdentifier(fk.reference(), identifier(reference + 1))
                                && sameNames(fk.referencedColumns(), keyFields(reference + 2));
                            default -> false;
                        }).toList();
                    if (matches.size() == 1) {
                        var match = matches.getFirst();
                        constraints.set(constraints.indexOf(match), new Constraint(identifier(i + 1), match.kind()));
                    }
                }
            }
            start = end + 1;
        }
    }

    private List<String> keyFields(int opening) {
        if (!is(opening, "(")) {
            return List.of();
        }
        var names = new ArrayList<String>();
        int end = closingParenthesis(opening);
        for (int i = opening + 1; i < end; i++) {
            if (i == opening + 1 || is(i - 1, ",")) {
                names.add(identifier(i));
            }
        }
        return names;
    }

    private static boolean sameNames(List<String> first, List<String> second) {
        return first.size() == second.size() && java.util.stream.IntStream.range(0, first.size())
            .allMatch(i -> SqliteIdentifiers.sameIdentifier(first.get(i), second.get(i)));
    }

    String generatedExpression(String column) {
        int start = find("(", 0) + 1;

        while (start < tokens.size() && !is(start, ")")) {
            int end = columnEnd(start);

            if (SqliteIdentifiers.sameIdentifier(identifier(start), column)) {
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

        throw new SqlExecutionException("SQLite generated column definition could not be read");
    }

    private int columnEnd(int start) {
        int i = start;

        while (i < tokens.size() && !is(i, ",") && !is(i, ")")) {
            i = is(i, "(") ? closingParenthesis(i) + 1 : i + 1;
        }

        return i;
    }

    Trigger trigger(Definition definition) {
        int timing = timingPosition();
        int event = eventPosition(timing);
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

        var kind = SqliteTriggerEvent.Kind.valueOf(keyword(event));

        return new Trigger(
            definition.name(),
            definition.namespace(),
            triggerTiming(timing),
            new SqliteTriggerEvent(kind, columns),
            condition,
            between(begin, end),
            definition.sql()
        );
    }

    private SqliteTriggerTiming triggerTiming(int position) {
        if (is(position, "INSTEAD")) {
            return SqliteTriggerTiming.INSTEAD_OF;
        }

        return is(position, "AFTER") ? SqliteTriggerTiming.AFTER : SqliteTriggerTiming.BEFORE;
    }

    @Nullable String triggerOwnerNamespace() {
        int event = eventPosition(timingPosition());
        int owner = ownerPosition(event);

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
            } else if (is(i, "BEGIN") && (is(i + 1, "SELECT") || is(i + 1, "WITH")
                || isWrite(i + 1))) {
                return i;
            }
        }

        throw new SqlExecutionException("SQLite trigger body could not be read");
    }

    private boolean isWrite(int position) {
        return position < tokens.size() && tokens.get(position).isWrite();
    }

    private String keyword(int position) {
        return tokens.get(position).text().toUpperCase(Locale.ROOT);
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

        throw new SqlExecutionException("SQLite schema expression could not be read");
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
        return Token.is(tokens, position, text);
    }

    private String between(int opening, int closing) {
        return sql.substring(tokens.get(opening).end(), tokens.get(closing).start()).strip();
    }

    private String identifier(int position) {
        return SqliteIdentifiers.schemaIdentifier(sql, tokens.get(position));
    }
}
