package org.databasebrowser.sqlite.schema.change;

import static org.databasebrowser.sqlite.sql.SqliteIdentifiers.sameIdentifier;
import static org.databasebrowser.sqlite.sql.SqliteTokenizer.Token.is;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.sqlite.sql.SqliteIdentifiers;
import org.databasebrowser.sqlite.sql.SqliteTokenizer;
import org.databasebrowser.sqlite.sql.SqliteTokenizer.Token;

/** Редактирует только выбранную часть CREATE TABLE. Остальные определения остаются исходным SQL. */
final class SqliteTableDefinition {
    private final String sql;
    private final List<Token> tokens;
    private final List<Part> parts = new ArrayList<>();
    private final String options;

    private record Part(int start, int end) {}

    SqliteTableDefinition(String sql) {
        this.sql = sql;
        tokens = sql == null ? List.of() : SqliteTokenizer.tokens(sql);
        if (!is(tokens, 0, "CREATE") || !is(tokens, 1, "TABLE") || !is(tokens, 3, "(")) {
            throw new UnsupportedFeatureException("Перестройка доступна только для обычных таблиц SQLite");
        }
        int start = 4;
        for (int i = start; i < tokens.size(); i++) {
            if (is(tokens, i, "(")) {
                i = closing(i);
            } else if (is(tokens, i, ",") || is(tokens, i, ")")) {
                parts.add(new Part(start, i));
                if (is(tokens, i, ")")) {
                    options = sql.substring(tokens.get(i).end());
                    return;
                }
                start = i + 1;
            }
        }
        throw unsupported();
    }

    private static UnsupportedFeatureException unsupported() {
        return new UnsupportedFeatureException("Не удалось однозначно определить изменяемую часть CREATE TABLE");
    }

    private int closing(int opening) {
        int depth = 1;
        for (int i = opening + 1; i < tokens.size(); i++) {
            if (is(tokens, i, "(")) {
                depth++;
            } else if (is(tokens, i, ")") && --depth == 0) {
                return i;
            }
        }
        throw unsupported();
    }

    private String identifier(int i) {
        return SqliteIdentifiers.schemaIdentifier(sql, tokens.get(i));
    }

    private String text(int start, int end) {
        return start == end ? "" : sql.substring(tokens.get(start).start(), tokens.get(end - 1).end());
    }

    private int kind(int start) {
        return is(tokens, start, "CONSTRAINT") ? start + 2 : start;
    }

    private String type(int i) {
        if (is(tokens, i, "PRIMARY")) return "PRIMARY KEY";
        if (is(tokens, i, "FOREIGN") || is(tokens, i, "REFERENCES")) return "FOREIGN KEY";
        if (is(tokens, i, "UNIQUE")) return "UNIQUE";
        if (is(tokens, i, "CHECK")) return "CHECK";
        return "";
    }

    private boolean tableConstraint(Part part) {
        return !type(kind(part.start())).isEmpty();
    }

    private boolean clauseStart(int i) {
        return !type(i).isEmpty() || is(tokens, i, "CONSTRAINT") || is(tokens, i, "DEFAULT")
            || is(tokens, i, "COLLATE") || is(tokens, i, "NULL")
            || (is(tokens, i, "NOT") && is(tokens, i + 1, "NULL"))
            || (is(tokens, i, "GENERATED") && (is(tokens, i + 1, "ALWAYS") || is(tokens, i + 1, "AS")))
            || (is(tokens, i, "AS") && is(tokens, i + 1, "("));
    }

    // Не разделяем NOT NULL, DEFAULT NULL, GENERATED ALWAYS AS и действия FK SET NULL/DEFAULT.
    private List<Part> clauses(Part column) {
        var result = new ArrayList<Part>();
        int start = -1;
        for (int i = column.start() + 1; i < column.end(); i++) {
            if (is(tokens, i, "(")) {
                i = closing(i);
            } else if (clauseStart(i)) {
                if (start >= 0 && is(tokens, i - 1, "SET") && is(tokens, kind(start), "REFERENCES")) {
                    continue;
                }
                if (start >= 0) {
                    result.add(new Part(start, i));
                }
                start = i;
                i = kind(i);
                if (is(tokens, i, "NOT") || is(tokens, i, "COLLATE") || is(tokens, i, "REFERENCES")) {
                    i++;
                } else if (is(tokens, i, "GENERATED")) {
                    i += is(tokens, i + 1, "ALWAYS") ? 2 : 1;
                } else if (is(tokens, i, "DEFAULT") && !is(tokens, i + 1, "(")) {
                    i++;
                }
            }
        }
        if (start >= 0) {
            result.add(new Part(start, column.end()));
        }
        return result;
    }

    private String render(String target, List<String> definitions) {
        return "CREATE TABLE " + target + " (\n    " + String.join(",\n    ", definitions) + "\n)" + options;
    }

    String add(String target, Constraint constraint) {
        var definitions = new ArrayList<String>();
        for (var part : parts) {
            definitions.add(text(part.start(), part.end()));
        }
        definitions.add(SqliteDdlRenderer.constraint(constraint));
        return render(target, definitions);
    }

    private boolean matches(Part clause, Constraint selected) {
        var start = clause.start();
        String name = is(tokens, start, "CONSTRAINT") ? identifier(start + 1) : null;
        return sameIdentifier(name, selected.name()) && type(kind(start)).equals(selected.kind().type());
    }

    String drop(String target, Constraint selected) {
        var definitions = new ArrayList<String>();
        int matches = 0;
        for (var part : parts) {
            if (tableConstraint(part)) {
                if (matches(part, selected)) {
                    matches++;
                } else {
                    definitions.add(text(part.start(), part.end()));
                }
                continue;
            }
            int start = part.start();
            var definition = new StringBuilder();
            for (var clause : clauses(part)) {
                if (matches(clause, selected)) {
                    definition.append(text(start, clause.start())).append(' ');
                    start = clause.end();
                    matches++;
                }
            }
            definitions.add(definition.append(text(start, part.end())).toString());
        }
        if (matches != 1) {
            throw unsupported();
        }
        return render(target, definitions);
    }

    String alter(String target, Column old, Column updated) {
        var definitions = new ArrayList<String>();
        boolean found = false;
        for (var part : parts) {
            if (tableConstraint(part) || !sameIdentifier(identifier(part.start()), old.name())) {
                definitions.add(text(part.start(), part.end()));
                continue;
            }
            found = true;
            var clauses = clauses(part);
            int end = clauses.isEmpty() ? part.end() : clauses.getFirst().start();
            var result = new StringBuilder(old.type().name().equals(updated.type().name())
                ? text(part.start(), end) : SqliteDdlRenderer.column(new Column(old.name(), updated.type(), true, null)));
            boolean nullableChanged = old.nullable() != updated.nullable();
            boolean valueChanged = !Objects.equals(old.value(), updated.value());
            boolean explicitNotNull = false;
            for (var clause : clauses) {
                int i = kind(clause.start());
                if (nullableChanged && (is(tokens, i, "NOT") || is(tokens, i, "NULL"))) {
                    explicitNotNull |= is(tokens, i, "NOT");
                    continue;
                }
                if (valueChanged && (is(tokens, i, "DEFAULT") || is(tokens, i, "GENERATED") || is(tokens, i, "AS"))) {
                    continue;
                }
                result.append(' ').append(text(clause.start(), clause.end()));
            }
            if (nullableChanged && updated.nullable() && !explicitNotNull) {
                throw new InvalidInputException("Нельзя снять NOT NULL, заданный первичным ключом " + old.name());
            }
            if (nullableChanged && !updated.nullable()) result.append(" NOT NULL");
            if (valueChanged) result.append(SqliteDdlRenderer.columnValue(updated));
            definitions.add(result.toString());
        }
        if (!found) throw unsupported();
        return render(target, definitions);
    }
}
