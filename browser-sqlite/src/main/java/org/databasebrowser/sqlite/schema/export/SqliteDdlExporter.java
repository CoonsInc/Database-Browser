package org.databasebrowser.sqlite.schema.export;

import static org.databasebrowser.sqlite.schema.read.SqliteSchemaCatalog.MAIN;
import static org.databasebrowser.sqlite.sql.SqliteIdentifiers.quoteIdentifier;

import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.Trigger;
import org.databasebrowser.core.port.DdlExporter;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaCatalog;
import org.databasebrowser.sqlite.sql.SqliteTokenizer;
import org.databasebrowser.sqlite.sql.SqliteTokenizer.Token;

import org.jspecify.annotations.Nullable;

public final class SqliteDdlExporter implements DdlExporter {

    @Override
    public String export(Database database) {
        StringBuilder script = new StringBuilder();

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

        if (!script.isEmpty() && hasAttachedDatabase(database)) {
            script.insert(0, "-- Attach the databases using their original schema names before restoring.\n\n");
        }

        return script.toString();
    }

    private static boolean hasAttachedDatabase(Database database) {
        return database.schemas().stream().anyMatch(schema -> SqliteSchemaCatalog.isAttached(schema.name())
            && (!schema.tables().isEmpty() || !schema.views().isEmpty() || !schema.unattachedTriggers().isEmpty()));
    }

    private static void append(StringBuilder script, Trigger trigger) {
        append(script, trigger.sourceSql(), trigger.sourceSchema());
    }

    private static void append(StringBuilder script, @Nullable String sql, String namespace) {
        if (sql == null) {
            return;
        }

        var tokens = SqliteTokenizer.tokens(sql);

        if (Token.is(tokens, 1, "VIRTUAL")) {
            script.append("-- Restore with the virtual table module loaded.\n");
        }

        if (!namespace.equals(MAIN)) {
            int name = Token.is(tokens, 1, "VIRTUAL") ? 3 : 2;

            if (Token.is(tokens, name, "IF") && Token.is(tokens, name + 1, "NOT")) {
                name += 3;
            }

            int start = tokens.get(name).start();
            sql = sql.substring(0, start) + quoteIdentifier(namespace) + "." + sql.substring(start);
            tokens = SqliteTokenizer.tokens(sql);
        }

        var last = tokens.get(tokens.size() - 1);
        script.append(sql, 0, last.end());

        if (!last.is(";")) {
            script.append(';');
        }

        script.append(sql.substring(last.end())).append("\n\n");
    }
}
