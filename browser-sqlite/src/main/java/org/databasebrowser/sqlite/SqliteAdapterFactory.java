package org.databasebrowser.sqlite;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.databasebrowser.core.domain.connections.ConnectionParam;
import org.databasebrowser.core.domain.connections.ConnectionParamType;
import org.databasebrowser.core.domain.connections.ConnectionValue;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.databasebrowser.core.port.AdapterFactory;
import org.databasebrowser.core.port.AdapterProvider;
import org.databasebrowser.sqlite.jdbc.SqliteErrors;
import org.sqlite.JDBC;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteOpenMode;

public final class SqliteAdapterFactory implements AdapterFactory {
    public static final String ID = "sqlite";

    private static final String LOCATION = "location";
    private static final String READ_ONLY = "readOnly";
    private static final String BUSY_TIMEOUT = "busyTimeoutMs";
    private static final List<ConnectionParam> PARAMS = List.of(
        new ConnectionParam(LOCATION, ConnectionParamType.PATH, false),
        new ConnectionParam(READ_ONLY, ConnectionParamType.BOOLEAN, false),
        new ConnectionParam(BUSY_TIMEOUT, ConnectionParamType.INTEGER, false));

    @Override
    public List<ConnectionParam> availableParams() {
        return PARAMS;
    }

    @Override
    public AdapterProvider connect(List<ConnectionValue> values) {
        Map<String, String> fields = new HashMap<>();
        for (ConnectionValue value : values) {
            if (PARAMS.stream().noneMatch(parameter -> parameter.name().equals(value.name()))
                || fields.putIfAbsent(value.name(), value.value()) != null) {
                throw new CoreException(ErrorCode.INVALID_INPUT, "Неизвестный или повторяющийся параметр");
            }
        }

        String mode = fields.getOrDefault(READ_ONLY, "false");
        if (!mode.equalsIgnoreCase("true") && !mode.equalsIgnoreCase("false")) {
            throw new CoreException(ErrorCode.INVALID_INPUT, "Укажите true или false для readOnly");
        }
        boolean readOnly = Boolean.parseBoolean(mode);
        String url = jdbcUrl(fields.get(LOCATION), readOnly);

        var config = new SQLiteConfig();
        config.setReadOnly(readOnly);
        config.setOpenMode(SQLiteOpenMode.OPEN_URI);
        config.enforceForeignKeys(true);
        config.setBusyTimeout(timeout(fields.getOrDefault(BUSY_TIMEOUT, "3000")));

        try {
            var connection = JDBC.createConnection(url, config.toProperties());
            try {
                try (var statement = connection.createStatement();
                     var rows = statement.executeQuery("PRAGMA main.schema_version")) {
                    rows.next();
                }
                String description = "SQLite " + connection.getMetaData().getDatabaseProductVersion();
                return new SqliteAdapter(connection, description, readOnly);
            } catch (SQLException | RuntimeException e) {
                try {
                    connection.close();
                } catch (SQLException cleanup) {
                    e.addSuppressed(SqliteErrors.failure(cleanup, ErrorCode.CONNECTION));
                }
                throw e;
            }
        } catch (SQLException e) {
            throw SqliteErrors.failure(e, ErrorCode.CONNECTION);
        }
    }

    private static String jdbcUrl(String location, boolean readOnly) {
        if (location == null || location.isBlank()) {
            throw new CoreException(ErrorCode.INVALID_INPUT, "Укажите путь к SQLite или :memory:");
        }
        if (location.equals(":memory:")) {
            if (readOnly) {
                throw new CoreException(ErrorCode.INVALID_INPUT, "База в памяти требует доступа на запись");
            }
            return "jdbc:sqlite::memory:";
        }

        try {
            return "jdbc:sqlite:" + Path.of(location).toAbsolutePath().normalize().toUri().toASCIIString();
        } catch (InvalidPathException e) {
            throw new CoreException(ErrorCode.INVALID_INPUT, "Некорректный путь к базе");
        }
    }

    private static int timeout(String value) {
        try {
            int timeout = Integer.parseInt(value);
            if (timeout >= 0) {
                return timeout;
            }
        } catch (NumberFormatException ignored) {
            // Используем то же сообщение для любого некорректного значения.
        }
        throw new CoreException(ErrorCode.INVALID_INPUT, "Укажите неотрицательное целое для busyTimeoutMs");
    }
}
