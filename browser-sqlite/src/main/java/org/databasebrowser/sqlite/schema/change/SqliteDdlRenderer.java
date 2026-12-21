package org.databasebrowser.sqlite.schema.change;

import static org.databasebrowser.sqlite.sql.SqliteIdentifiers.quoteIdentifier;

import java.util.ArrayList;
import java.util.List;

import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.Index;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.columns.DefaultValue;
import org.databasebrowser.core.domain.columns.GeneratedValue;
import org.databasebrowser.core.domain.constraints.ColumnsDetail;
import org.databasebrowser.core.domain.constraints.ExpressionDetail;
import org.databasebrowser.core.domain.constraints.ReferenceDetail;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.sqlite.domain.columns.SqliteDataType;
import org.databasebrowser.sqlite.domain.columns.SqliteGeneratedMode;
import org.databasebrowser.sqlite.domain.constraints.SqliteConstraintKind;
import org.databasebrowser.sqlite.sql.SqliteStatements;
import org.databasebrowser.sqlite.sql.SqliteTokenizer;

import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Name;
import org.jooq.Query;
import org.jooq.SQLDialect;
import org.jooq.Select;
import org.jooq.conf.RenderKeywordCase;
import org.jooq.conf.Settings;
import org.jooq.impl.CustomCondition;
import org.jooq.impl.DSL;
import org.jooq.impl.ParserException;

final class SqliteDdlRenderer {

    private static final DSLContext DDL = DSL.using(SQLDialect.SQLITE,
        new Settings().withParseDialect(SQLDialect.SQLITE).withRenderKeywordCase(RenderKeywordCase.UPPER));

    private SqliteDdlRenderer() {}

    static String dropTable(String schema, String table) {
        return DDL.render(DDL.dropTable(qualifiedName(schema, table)));
    }

    static String addColumn(String schema, String table, Column column) {
        return "ALTER TABLE " + qualified(schema, table) + " ADD COLUMN " + column(column);
    }

    static String renameColumn(String schema, String table, String oldName, String newName) {
        return DDL.render(DDL.alterTable(qualifiedName(schema, table)).renameColumn(name(oldName)).to(name(newName)));
    }

    static String dropColumn(String schema, String table, String column) {
        return DDL.render(DDL.alterTable(qualifiedName(schema, table)).dropColumn(name(column)));
    }

    static String dropIndex(String schema, String index) {
        return DDL.render(DDL.dropIndex(qualifiedName(schema, index)));
    }

    static String dropView(String schema, String view) {
        return DDL.render(DDL.dropView(qualifiedName(schema, view)));
    }

    static String createIndex(String schema, String table, Index index) {
        Name indexName = qualifiedName(schema, index.name());
        var create = index.unique() ? DDL.createUniqueIndex(indexName) : DDL.createIndex(indexName);
        var on = create.on(DSL.table(name(table)), DSL.field(DSL.raw(index.terms())));

        return DDL.render(index.predicate() == null ? on : on.where(rawCondition(index.predicate())));
    }

    static String createView(String schema, String name, View view) {
        if (!view.triggers().isEmpty()) {
            throw new UnsupportedFeatureException("Создайте триггеры представления " + view.name() + " отдельно");
        }

        validateViewQuery(view);

        return DDL.render(DDL.createView(qualifiedName(schema, name), names(view.columns()))
            .as(DSL.raw(view.query())));
    }

    private static void validateViewQuery(View view) {
        String sql = view.query();
        String error = "Для представления " + view.name() + " укажите один запрос чтения без изменения данных";
        var tokens = SqliteTokenizer.tokens(sql);
        if (tokens.isEmpty() || (!tokens.getFirst().is("SELECT") && !tokens.getFirst().is("WITH")
            && !tokens.getFirst().is("VALUES"))) {
            throw new InvalidInputException(error);
        }
        new SqliteStatements(sql).validateSingleStatement();
        Query[] queries;

        try {
            queries = DDL.parser().parse(sql).queries();
        } catch (ParserException e) {
            // SQLite проверит исходный запрос при подготовке CREATE VIEW, включая свой синтаксис GLOB и MATCH.
            return;
        }

        if (queries.length != 1 || !(queries[0] instanceof Select<?>)) {
            throw new InvalidInputException(error);
        }
    }

    static String createTable(String schema, Table table) {
        String target = qualified(schema, table.name());

        if (!table.indexes().isEmpty() || !table.triggers().isEmpty()) {
            throw new UnsupportedFeatureException("Создайте индексы и триггеры отдельно");
        }

        List<String> definitions = new ArrayList<>();
        table.columns().forEach(column -> definitions.add(column(column)));
        table.constraints().forEach(constraint -> definitions.add(constraint(constraint)));

        return "CREATE TABLE " + target + " (\n    " + String.join(",\n    ", definitions) + "\n)";
    }

    private static String column(Column column) {
        String type = column.type().name();
        String declared = "";

        if (!type.isEmpty()) {
            declared = " " + (SqliteDataType.isStandard(type) ? type : identifier(type));
        }

        String nullability = column.nullable() ? "" : " NOT NULL";

        return identifier(column.name()) + declared + nullability + columnValue(column);
    }

    private static String columnValue(Column column) {
        if (column.value() != null) {
            SqliteConstraintChecks.expressions(column.value().expression(), false);
        }
        if (column.value() instanceof DefaultValue fallback) {
            return " DEFAULT (" + fallback.expression() + ")";
        }

        if (column.value() instanceof GeneratedValue generated) {
            String mode = generated.mode().type();

            if (!SqliteGeneratedMode.supports(mode)) {
                throw new UnsupportedFeatureException("Для столбца " + column.name() + " выберите VIRTUAL или STORED");
            }

            return " GENERATED ALWAYS AS (" + generated.expression() + ") " + mode;
        }

        return "";
    }

    private static String constraint(Constraint constraint) {
        var kind = constraint.kind();

        if (!(kind instanceof SqliteConstraintKind sqliteKind)) {
            throw new UnsupportedFeatureException("Выберите вид ограничения из списка текущего подключения");
        }

        var ddl = constraint.name() == null ? DSL.constraint() : DSL.constraint(name(constraint.name()));

        return switch (kind.detail()) {
            case ColumnsDetail columns -> DDL.render(sqliteKind.isPrimaryKey()
                ? ddl.primaryKey(names(columns.columns())) : ddl.unique(names(columns.columns())));
            case ExpressionDetail expression -> DDL.render(ddl.check(rawCondition(expression.expression())));
            case ReferenceDetail reference -> DDL.render(ddl.foreignKey(names(reference.columns()))
                .references(name(reference.reference()), names(reference.referencedColumns())));
        };
    }

    private static Condition rawCondition(String sql) {
        return CustomCondition.of(context -> context.sql(sql));
    }

    private static String qualified(String schema, String name) {
        return identifier(schema) + "." + identifier(name);
    }

    private static Name qualifiedName(String schema, String name) {
        return DSL.quotedName(validatedName(schema), validatedName(name));
    }

    private static Name[] names(List<String> names) {
        return names.stream().map(SqliteDdlRenderer::name).toArray(Name[]::new);
    }

    private static Name name(String name) {
        return DSL.quotedName(validatedName(name));
    }

    private static String identifier(String name) {
        return quoteIdentifier(validatedName(name));
    }

    private static String validatedName(String name) {
        if (name == null || name.isBlank() || name.indexOf('\0') >= 0) {
            throw new InvalidInputException("Укажите имя объекта схемы");
        }

        return name;
    }
}
