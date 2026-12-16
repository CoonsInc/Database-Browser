package org.databasebrowser.sqlite.schema.change;

import static org.databasebrowser.sqlite.sql.SqliteSql.quoteIdentifier;
import static org.databasebrowser.sqlite.sql.SqliteSql.sameIdentifier;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.Constraint;
import org.databasebrowser.core.domain.Index;
import org.databasebrowser.core.domain.SchemaChangeDraft;
import org.databasebrowser.core.domain.Table;
import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.columns.DefaultValue;
import org.databasebrowser.core.domain.columns.GeneratedValue;
import org.databasebrowser.core.domain.constraints.ColumnsDetail;
import org.databasebrowser.core.domain.constraints.ExpressionDetail;
import org.databasebrowser.core.domain.constraints.ReferenceDetail;
import org.databasebrowser.core.domain.error.ChangeOutcomeUnknownException;
import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.core.port.SchemaChange;
import org.databasebrowser.sqlite.SqliteVocabulary;
import org.databasebrowser.sqlite.domain.SqliteConstraintKind;
import org.databasebrowser.sqlite.jdbc.SqliteErrors;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaReader;
import org.databasebrowser.sqlite.sql.SqliteSql;
import org.jspecify.annotations.Nullable;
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
import org.sqlite.SQLiteConnection;
import org.sqlite.SQLiteErrorCode;

public final class SqliteSchemaChange implements SchemaChange {
    private static final DSLContext DDL = DSL.using(SQLDialect.SQLITE,
        new Settings().withParseDialect(SQLDialect.SQLITE).withRenderKeywordCase(RenderKeywordCase.UPPER));

    private final SQLiteConnection connection;
    private final SqliteSchemaReader reader;

    public SqliteSchemaChange(SQLiteConnection connection, SqliteSchemaReader reader) {
        this.connection = connection;
        this.reader = reader;
    }

    @Override
    public SchemaChangeDraft prepareCreateTable(String schema, Table table) {
        return prepare(() -> List.of(createTable(qualified(schema, table.name()), table)));
    }

    @Override
    public SchemaChangeDraft prepareDropTable(String schema, String table) {
        return prepare(() -> List.of(DDL.render(DDL.dropTable(qualifiedName(schema, table)))),
            "Данные удаляемой таблицы будут потеряны", null);
    }

    @Override
    public SchemaChangeDraft prepareAddColumn(String schema, String table, Column column) {
        return prepare(() -> List.of("ALTER TABLE " + qualified(schema, table) + " ADD COLUMN " + column(column)));
    }

    @Override
    public SchemaChangeDraft prepareRenameColumn(String schema, String table, String oldName, String newName) {
        return prepare(() -> List.of(DDL.render(DDL.alterTable(qualifiedName(schema, table))
            .renameColumn(name(oldName)).to(name(newName)))));
    }

    @Override
    public SchemaChangeDraft prepareDropColumn(String schema, String table, String column) {
        return prepare(() -> List.of(DDL.render(DDL.alterTable(qualifiedName(schema, table)).dropColumn(name(column)))),
            "Данные удаляемого столбца будут потеряны", null);
    }

    @Override
    public SchemaChangeDraft prepareCreateIndex(String schema, String table, Index index) {
        return prepare(() -> List.of(createIndex(schema, table, index)));
    }

    @Override
    public SchemaChangeDraft prepareDropIndex(String schema, String index) {
        return prepare(() -> List.of(DDL.render(DDL.dropIndex(qualifiedName(schema, index)))));
    }

    @Override
    public SchemaChangeDraft prepareCreateView(String schema, View view) {
        return prepare(() -> List.of(createView(schema, view.name(), view)));
    }

    @Override
    public SchemaChangeDraft prepareReplaceView(String schema, View view) {
        return prepare(() -> replaceView(schema, view), null,
            () -> createView(schema, "dbbrowser_probe_" + UUID.randomUUID(), view));
    }

    @Override
    public SchemaChangeDraft prepareDropView(String schema, String view) {
        return prepare(() -> List.of(DDL.render(DDL.dropView(qualifiedName(schema, view)))));
    }

    private SchemaChangeDraft prepare(Supplier<List<String>> generate) {
        return prepare(generate, null, null);
    }

    private SchemaChangeDraft prepare(Supplier<List<String>> generate, @Nullable String warning,
        @Nullable Supplier<String> replacementProbe) {
        Object revision = reader.getDatabaseVersion();
        List<String> sql = List.of();
        try {
            if (!safeConfiguration()) {
                return blocked(sql, revision, "Для изменения схемы включите внешние ключи и выключите writable_schema и legacy_alter_table");
            }

            sql = generate.get();
            validate(sql, replacementProbe);

            List<String> warnings = warning == null ? List.of() : List.of(warning);
            return new SchemaChangeDraft(String.join(";\n\n", sql), warnings, List.of(), revision);
        } catch (ConflictException | UnsupportedFeatureException e) {
            throw e;
        } catch (CoreException e) {
            return blocked(sql, revision, e.getMessage());
        } catch (SQLException e) {
            return blocked(sql, revision, SqliteErrors.sqlFailure(e).getMessage());
        }
    }

    private void validate(List<String> sql, @Nullable Supplier<String> replacementProbe) throws SQLException {
        for (String statement : sql) {
            SqliteSql.validateSingleStatement(statement);
        }

        for (int i = 0; i < sql.size(); i++) {
            String statement = replacementProbe != null && i == 1 ? replacementProbe.get() : sql.get(i);
            try (var prepared = connection.prepareStatement("EXPLAIN " + statement)) {
                // Проверяем компиляцию будущей команды без изменения схемы.
            }
        }
    }

    @Override
    public void apply(SchemaChangeDraft draft) {
        if (draft.blocked()) {
            throw new InvalidInputException("Нельзя применить план с ошибками");
        }

        var statements = SqliteSql.splitStatements(draft.ddl());
        statements.forEach(SqliteSql::validateScriptStatement);
        var db = connection.getDatabase();
        try {
            db.exec("BEGIN IMMEDIATE", false);
        } catch (SQLException e) {
            if (e.getErrorCode() == SQLiteErrorCode.SQLITE_BUSY_SNAPSHOT.code) {
                throw new ConflictException("База изменилась. Подготовьте новый предпросмотр",
                    e.getErrorCode(), e.getSQLState());
            }
            throw SqliteErrors.sqlFailure(e);
        }

        try {
            if (!Objects.equals(draft.revision(), reader.getDatabaseVersion()) || !safeConfiguration()) {
                throw conflict();
            }
            for (String statement : statements) {
                db.exec(statement, false);
            }
            db.exec("COMMIT", false);
        } catch (SQLException | RuntimeException e) {
            try {
                db.exec("ROLLBACK", false);
            } catch (SQLException cleanup) {
                var unknown = new ChangeOutcomeUnknownException("Не удалось подтвердить откат SQLite");
                unknown.addSuppressed(SqliteErrors.sqlFailure(cleanup));
                throw unknown;
            }
            if (e instanceof SQLException error) {
                throw SqliteErrors.sqlFailure(error);
            }
            throw (RuntimeException) e;
        }
    }

    private List<String> replaceView(String schema, View replacement) {
        if (reader.hasViewTriggers(schema, replacement.name()) || !replacement.triggers().isEmpty()) {
            throw new UnsupportedFeatureException("Замена требует одноимённого представления без триггеров");
        }
        return List.of(DDL.render(DDL.dropView(qualifiedName(schema, replacement.name()))),
            createView(schema, replacement.name(), replacement));
    }

    private static String createIndex(String schema, String table, Index index) {
        Name indexName = qualifiedName(schema, index.name());
        var create = index.unique() ? DDL.createUniqueIndex(indexName) : DDL.createIndex(indexName);
        var on = create.on(DSL.table(name(table)), DSL.field(DSL.raw(index.terms())));
        return DDL.render(index.predicate() == null ? on : on.where(rawCondition(index.predicate())));
    }

    private static String createView(String schema, String name, View view) {
        if (!view.triggers().isEmpty()) {
            throw unsupported();
        }
        validateViewQuery(view.query());
        return DDL.render(DDL.createView(qualifiedName(schema, name), names(view.columns()))
            .as(DSL.raw(view.query())));
    }

    private static void validateViewQuery(String sql) {
        SqliteSql.validateSingleStatement(sql);
        Query[] queries;
        try {
            queries = DDL.parser().parse(sql).queries();
        } catch (ParserException e) {
            // SQLite проверит исходный запрос при подготовке CREATE VIEW, включая свой синтаксис GLOB и MATCH.
            return;
        }
        if (queries.length != 1 || !(queries[0] instanceof Select<?>)) {
            throw new InvalidInputException("Укажите запрос для представления");
        }
    }

    private static String createTable(String target, Table table) {
        if (!table.indexes().isEmpty() || !table.triggers().isEmpty()) {
            throw new UnsupportedFeatureException("Создайте индексы и триггеры отдельно");
        }
        List<String> definitions = new ArrayList<>();
        table.columns().forEach(column -> definitions.add(column(column)));
        boolean hasPrimaryKey = false;
        for (var constraint : table.constraints()) {
            if (constraint.kind() instanceof SqliteConstraintKind
                && constraint.kind().type().equals(SqliteConstraintKind.PRIMARY_KEY.type())) {
                if (hasPrimaryKey) {
                    throw new InvalidInputException("Укажите один первичный ключ");
                }
                hasPrimaryKey = true;
            }
            definitions.add(constraint(constraint));
        }
        return "CREATE TABLE " + target + " (\n    " + String.join(",\n    ", definitions) + "\n)";
    }

    private static String column(Column column) {
        String type = column.type().name();
        String declared = type.isEmpty() ? "" : " " + (SqliteVocabulary.hasStandardType(type)
            ? type : identifier(type));
        return identifier(column.name()) + declared + (column.nullable() ? "" : " NOT NULL") + columnValue(column);
    }

    private static String columnValue(Column column) {
        if (column.value() instanceof DefaultValue fallback) {
            return " DEFAULT (" + fallback.expression() + ")";
        }
        if (column.value() instanceof GeneratedValue generated) {
            String mode = generated.mode().type();
            if (!sameIdentifier(mode, "VIRTUAL") && !sameIdentifier(mode, "STORED")) {
                throw unsupported();
            }
            return " GENERATED ALWAYS AS (" + generated.expression() + ") " + mode;
        }
        return "";
    }

    private static String constraint(Constraint constraint) {
        var kind = constraint.kind();
        if (!(kind instanceof SqliteConstraintKind)) {
            throw unsupported();
        }
        var ddl = constraint.name() == null ? DSL.constraint() : DSL.constraint(name(constraint.name()));
        if (kind.detail() instanceof ColumnsDetail columns) {
            return DDL.render(kind.type().equals(SqliteConstraintKind.PRIMARY_KEY.type())
                ? ddl.primaryKey(names(columns.columns())) : ddl.unique(names(columns.columns())));
        }
        if (kind.detail() instanceof ExpressionDetail expression) {
            return DDL.render(ddl.check(rawCondition(expression.expression())));
        }
        if (kind.detail() instanceof ReferenceDetail reference) {
            return DDL.render(ddl.foreignKey(names(reference.columns()))
                .references(name(reference.reference()), names(reference.referencedColumns())));
        }
        throw unsupported();
    }

    private static Condition rawCondition(String sql) {
        return CustomCondition.of(context -> context.sql(sql));
    }

    private boolean safeConfiguration() throws SQLException {
        return reader.pragma("foreign_keys") == 1 && reader.pragma("writable_schema") == 0
            && reader.pragma("legacy_alter_table") == 0;
    }

    private static String qualified(String schema, String name) {
        return identifier(schema) + "." + identifier(name);
    }

    private static Name qualifiedName(String schema, String name) {
        return DSL.quotedName(validatedName(schema), validatedName(name));
    }

    private static Name[] names(List<String> names) {
        return names.stream().map(SqliteSchemaChange::name).toArray(Name[]::new);
    }

    private static Name name(String name) {
        return DSL.quotedName(validatedName(name));
    }

    private static String identifier(String name) {
        return quoteIdentifier(validatedName(name));
    }

    private static String validatedName(String name) {
        if (name == null || name.isBlank() || name.indexOf(0) >= 0) {
            throw new InvalidInputException("Укажите имя объекта схемы");
        }
        return name;
    }

    private static SchemaChangeDraft blocked(List<String> sql, Object revision, String message) {
        return new SchemaChangeDraft(String.join(";\n\n", sql), List.of(), List.of(message), revision);
    }

    private static CoreException unsupported() {
        return new UnsupportedFeatureException("Изменение требует перестройки таблицы или не поддерживается SQLite");
    }

    private static CoreException conflict() {
        return new ConflictException("База изменилась. Подготовьте новый предпросмотр");
    }
}
