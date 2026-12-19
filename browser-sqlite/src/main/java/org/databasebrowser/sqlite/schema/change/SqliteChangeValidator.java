package org.databasebrowser.sqlite.schema.change;

import java.sql.SQLException;
import java.util.List;

import org.databasebrowser.core.domain.View;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaCatalog;
import org.databasebrowser.sqlite.sql.SqliteStatements;

import org.sqlite.SQLiteConnection;

final class SqliteChangeValidator {

    record DdlCommand(String sql, String probe) {

        DdlCommand(String sql) {
            this(sql, sql);
        }
    }

    private final SQLiteConnection connection;
    private final SqliteSchemaCatalog catalog;

    SqliteChangeValidator(SQLiteConnection connection, SqliteSchemaCatalog catalog) {
        this.connection = connection;
        this.catalog = catalog;
    }

    boolean safeConfiguration() throws SQLException {
        return catalog.pragma("foreign_keys") == 1 && catalog.pragma("writable_schema") == 0
            && catalog.pragma("legacy_alter_table") == 0;
    }

    void requireReplaceableView(String schema, View view) {
        if (catalog.hasViewTriggers(schema, view.name()) || !view.triggers().isEmpty()) {
            throw new UnsupportedFeatureException("Замена требует одноимённого представления без триггеров");
        }
    }

    void validate(List<DdlCommand> commands) throws SQLException {
        for (var command : commands) {
            new SqliteStatements(command.sql()).validateSingleStatement();
        }

        for (var command : commands) {
            try (var prepared = connection.prepareStatement("EXPLAIN " + command.probe())) {
                // Проверяем компиляцию будущей команды без изменения схемы.
            }
        }
    }
}
