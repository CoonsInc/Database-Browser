package org.databasebrowser.sqlite.schema.change;

import static org.databasebrowser.sqlite.sql.SqliteIdentifiers.quoteIdentifier;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.Index;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.constraints.ColumnConstraintKind;
import org.databasebrowser.core.domain.constraints.ColumnsDetail;
import org.databasebrowser.core.domain.constraints.ExpressionDetail;
import org.databasebrowser.core.domain.constraints.ReferenceDetail;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.SqlExecutionException;
import org.databasebrowser.sqlite.sql.SqliteIdentifiers;
import org.databasebrowser.sqlite.sql.SqliteTokenizer;
import org.databasebrowser.sqlite.sql.SqliteTokenizer.Token;

/** После проверки имён и структуры в ChangeValidator. Запросы возвращают только факт нарушения. */
final class SqliteConstraintChecks {
    private final Connection connection;

    SqliteConstraintChecks(Connection connection) {
        this.connection = connection;
    }

    static String qualified(String schema, String table) {
        return quoteIdentifier(schema) + "." + quoteIdentifier(table);
    }

    boolean exists(String query) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(query + " LIMIT 1")) {
            return rows.next();
        }
    }

    void required(String schema, String table, String column) throws SQLException {
        if (exists("SELECT 1 FROM " + qualified(schema, table) + " WHERE " + quoteIdentifier(column) + " IS NULL")) {
            throw new InvalidInputException("В столбце " + table + "." + column
                + " есть NULL. Заполните его перед добавлением NOT NULL или PRIMARY KEY");
        }
    }

    void add(String schema, String table, Constraint constraint) {
        try {
            validateRows(schema, table, constraint);
        } catch (SQLException e) {
            String target = constraint.kind().type() + " таблицы " + table;
            throw new SqlExecutionException(SqliteChangeValidator.diagnostic(target, e), e.getErrorCode(), e.getSQLState()).withCause(e);
        }
    }

    private void validateRows(String schema, String table, Constraint constraint) throws SQLException {
        String target = qualified(schema, table);
        switch (constraint.kind().detail()) {
            case ColumnsDetail key -> {
                if (((ColumnConstraintKind) constraint.kind()).isPrimaryKey()) {
                    for (String column : key.columns()) {
                        required(schema, table, column);
                    }
                }
                unique(target, key.columns().stream().map(SqliteIdentifiers::quoteIdentifier).toList(),
                    null, constraint.kind().type() + " таблицы " + table + key.columns());
            }
            case ExpressionDetail check -> {
                expressions(check.expression(), false);
                // Контекст CHECK запрещает подзапросы и параметры даже на пустой таблице.
                var fields = columns(schema, table, false).stream().map(SqliteIdentifiers::quoteIdentifier).toList();
                String ddl = "CREATE TABLE " + qualified(schema, "check_" + UUID.randomUUID()) + " ("
                    + String.join(",", fields) + ", CHECK (" + check.expression() + "\n))";
                try (var ignored = connection.prepareStatement("EXPLAIN " + SqliteIdentifiers.strictIdentifiers(ddl, null))) {
                    // Только компиляция. Таблица не создаётся.
                }
                if (exists("SELECT 1 FROM " + target + " WHERE NOT (" + check.expression() + "\n)")) {
                    throw new InvalidInputException("В таблице " + table
                        + " есть строки, нарушающие CHECK. Исправьте данные или условие");
                }
            }
            case ReferenceDetail fk -> foreignKey(schema, table, fk);
        }
    }

    private List<String> columns(String schema, String table, boolean primary) throws SQLException {
        var fields = new ArrayList<String>();
        String order = primary ? " WHERE pk > 0 ORDER BY pk" : " ORDER BY cid";
        try (var query = connection.prepareStatement("SELECT name FROM pragma_table_xinfo(?, ?)" + order)) {
            query.setString(1, table);
            query.setString(2, schema);
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    fields.add(rows.getString(1));
                }
            }
        }
        return fields;
    }

    private void foreignKey(String schema, String table, ReferenceDetail fk) throws SQLException {
        var parent = fk.referencedColumns().isEmpty() ? columns(schema, fk.reference(), true) : fk.referencedColumns();
        if (parent.size() != fk.columns().size()) {
            throw new InvalidInputException("Проверьте число столбцов первичного ключа " + fk.reference());
        }
        var present = new ArrayList<String>();
        var pairs = new ArrayList<String>();
        for (int i = 0; i < parent.size(); i++) {
            String child = "c." + quoteIdentifier(fk.columns().get(i));
            present.add(child + " IS NOT NULL");
            // Унарный плюс снимает affinity дочерней колонки. Сравнение задаёт родитель.
            pairs.add("p." + quoteIdentifier(parent.get(i)) + " = +" + child);
        }
        if (exists("SELECT 1 FROM " + qualified(schema, table) + " c WHERE " + String.join(" AND ", present)
            + " AND NOT EXISTS (SELECT 1 FROM " + qualified(schema, fk.reference()) + " p WHERE "
            + String.join(" AND ", pairs) + ")")) {
            throw new InvalidInputException("Для строк " + table + fk.columns() + " нет родителя "
                + fk.reference() + parent + ". Исправьте ссылки перед добавлением FOREIGN KEY");
        }
    }

    void index(String schema, String table, Index index) throws SQLException {
        var terms = expressions(index.terms(), true);
        if (index.predicate() != null) {
            expressions(index.predicate(), false);
        }
        if (index.unique()) {
            unique(qualified(schema, table), terms, index.predicate(), "уникального индекса " + index.name()
                + " таблицы " + table);
        }
    }

    private void unique(String target, List<String> terms, String predicate, String context) throws SQLException {
        String filter = predicate == null ? "" : " WHERE (" + predicate + "\n)";
        String nonNull = terms.stream().map(t -> "(" + t + "\n) IS NOT NULL").collect(Collectors.joining(" AND "));
        // Позиции SELECT сохраняют COLLATE и не превращают константу в номер поля GROUP BY.
        String positions = IntStream.rangeClosed(1, terms.size())
            .mapToObj(Integer::toString).collect(Collectors.joining(","));
        if (exists("SELECT 1 FROM (SELECT " + String.join("\n,", terms) + "\n FROM " + target + filter
            + " GROUP BY " + positions + " HAVING count(*) > 1 AND " + nonNull + ")")) {
            throw new InvalidInputException("Нельзя обеспечить уникальность для " + context
                + ". Устраните повторяющиеся комбинации значений");
        }
    }

    /** Разделяет только верхний уровень. Направление сортировки не участвует в равенстве. */
    static List<String> expressions(String sql, boolean indexTerms) {
        var tokens = SqliteTokenizer.tokens(sql);
        var result = new ArrayList<String>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i <= tokens.size(); i++) {
            if (i == tokens.size() || (depth == 0 && Token.is(tokens, i, ","))) {
                int end = i;
                if (indexTerms && end > start + 1 && (Token.is(tokens, end - 1, "ASC") || Token.is(tokens, end - 1, "DESC"))
                    && !Token.is(tokens, end - 2, "COLLATE")) {
                    end--;
                }
                if (depth != 0 || end == start || (!indexTerms && i < tokens.size())) {
                    throw new InvalidInputException("Проверьте выражение, запятые и парность скобок");
                }
                result.add(sql.substring(tokens.get(start).start(), tokens.get(end - 1).end()));
                start = i + 1;
            } else if (Token.is(tokens, i, "(")) {
                depth++;
            } else if (Token.is(tokens, i, ";") || (Token.is(tokens, i, ")") && --depth < 0)) {
                throw new InvalidInputException("Укажите выражение без дополнительных команд и лишних скобок");
            }
        }
        return result;
    }

    void drop(String schema, Table table, int position) throws SQLException {
        var selected = table.constraints().get(position);
        if (!(selected.kind() instanceof ColumnConstraintKind key) || !key.isPrimaryKey()) {
            return;
        }
        try (var query = connection.prepareStatement(
            "SELECT wr FROM pragma_table_list WHERE schema=? COLLATE NOCASE AND name=? COLLATE NOCASE")) {
            query.setString(1, schema);
            query.setString(2, table.name());
            try (var rows = query.executeQuery()) {
                if (rows.next() && rows.getBoolean(1)) {
                    throw new InvalidInputException("Таблице " + table.name()
                        + " WITHOUT ROWID необходим PRIMARY KEY. Сохраните ключ");
                }
            }
        }
        if (table.sourceSql() != null && SqliteTokenizer.tokens(table.sourceSql()).stream().anyMatch(t -> t.is("AUTOINCREMENT"))) {
            throw new InvalidInputException("В таблице " + table.name()
                + " AUTOINCREMENT требует INTEGER PRIMARY KEY. Сохраните ключ");
        }
        if (key.detail().columns().size() == 1) {
            try (var query = connection.prepareStatement("""
                SELECT 1 FROM pragma_table_xinfo(?, ?) WHERE pk=1 AND type='INTEGER' COLLATE NOCASE
                AND NOT EXISTS (SELECT 1 FROM pragma_index_list(?, ?) WHERE origin='pk')
                """)) {
                for (int i : List.of(1, 3)) {
                    query.setString(i, table.name());
                    query.setString(i + 1, schema);
                }
                try (var rows = query.executeQuery()) {
                    if (rows.next()) {
                        throw new InvalidInputException("Сохраните INTEGER PRIMARY KEY " + table.name()
                            + "." + key.detail().columns().getFirst() + ". Он связан с rowid и автоматической выдачей ключа");
                    }
                }
            }
        }
    }
}
