package org.databasebrowser.sqlite.schema.export;

import static org.databasebrowser.sqlite.sql.SqliteSql.quoteIdentifier;

import java.util.List;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Trigger;
import org.databasebrowser.core.port.DdlExporter;
import org.databasebrowser.sqlite.sql.SqliteSql;
import org.jspecify.annotations.Nullable;

public final class SqliteDdlExporter implements DdlExporter {
    @Override
    public String export(Database database) {
        StringBuilder script = new StringBuilder();
        if (hasAttachedDatabase(database)) {
            script.append("-- Attach the databases using their original schema names before restoring.\n\n");
        }

        for (var schema : database.schemas()) {
            schema.tables().forEach(table -> append(script, table.sourceSql(), schema.name()));
        }
        for (var schema : database.schemas()) {
            schema.views().forEach(view -> append(script, view.sourceSql(), schema.name()));
        }
        for (var schema : database.schemas()) {
            for (var table : schema.tables()) {
                table.indexes().forEach(index -> append(script, index.sourceSql(), schema.name()));
            }
        }
        for (var schema : database.schemas()) {
            schema.tables().forEach(table -> table.triggers().forEach(trigger -> append(script, trigger)));
            schema.views().forEach(view -> view.triggers().forEach(trigger -> append(script, trigger)));
            schema.unattachedTriggers().forEach(trigger -> append(script, trigger));
        }
        return script.toString();
    }

    @Override
    public List<String> warnings(Database database) {
        return hasAttachedDatabase(database)
            ? List.of("Для восстановления подключите базы под исходными именами схем") : List.of();
    }

    private static boolean hasAttachedDatabase(Database database) {
        return database.schemas().stream().anyMatch(schema -> !schema.name().equals("main")
            && !schema.name().equals("temp"));
    }

    private static void append(StringBuilder script, Trigger trigger) {
        append(script, trigger.sourceSql(), trigger.sourceSchema());
    }

    private static void append(StringBuilder script, @Nullable String sql, String namespace) {
        if (sql == null) {
            return;
        }
        var tokens = SqliteSql.tokens(sql);
        if (SqliteSql.is(tokens, 1, "VIRTUAL")) {
            script.append("-- Restore with the virtual table module loaded.\n");
        }
        if (!namespace.equals("main")) {
            int name = SqliteSql.is(tokens, 1, "VIRTUAL") ? 3 : 2;
            if (SqliteSql.is(tokens, name, "IF") && SqliteSql.is(tokens, name + 1, "NOT")) {
                name += 3;
            }
            int start = tokens.get(name).start();
            sql = sql.substring(0, start) + quoteIdentifier(namespace) + "." + sql.substring(start);
            tokens = SqliteSql.tokens(sql);
        }
        var last = tokens.get(tokens.size() - 1);
        script.append(sql, 0, last.end());
        if (!last.is(";")) {
            script.append(';');
        }
        script.append(sql.substring(last.end())).append("\n\n");
    }
}
