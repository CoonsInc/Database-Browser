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
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.port.AdapterFactory;
import org.databasebrowser.core.port.AdapterProvider;
import org.databasebrowser.sqlite.jdbc.SqliteErrors;

import org.sqlite.JDBC;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteOpenMode;

public final class SqliteAdapterFactory implements AdapterFactory {

    public static final String ID = "sqlite";
    private static final int DEFAULT_BUSY_TIMEOUT_MS = 3000;

    private static final String JDBC_PREFIX = "jdbc:sqlite:";
    private static final String MEMORY_LOCATION = ":memory:";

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
                throw new InvalidInputException("Неизвестный или повторяющийся параметр");
            }
        }

        String mode = fields.getOrDefault(READ_ONLY, "false");

        if (!mode.equalsIgnoreCase("true") && !mode.equalsIgnoreCase("false")) {
            throw new InvalidInputException("Укажите true или false для readOnly");
        }

        boolean readOnly = Boolean.parseBoolean(mode);
        String url = jdbcUrl(fields.get(LOCATION), readOnly);

        var config = new SQLiteConfig();
        config.setReadOnly(readOnly);
        config.setOpenMode(SQLiteOpenMode.OPEN_URI);
        config.enforceForeignKeys(true);
        config.setBusyTimeout(fields.containsKey(BUSY_TIMEOUT)
            ? timeout(fields.get(BUSY_TIMEOUT)) : DEFAULT_BUSY_TIMEOUT_MS);

        try {
            var connection = JDBC.createConnection(url, config.toProperties());

            try {
                try (var statement = connection.createStatement();
                     var rows = statement.executeQuery("PRAGMA main.schema_version")) {
                    rows.next();
                }

                return new SqliteAdapter(connection, readOnly);
            } catch (SQLException | RuntimeException e) {
                try {
                    connection.close();
                } catch (SQLException cleanup) {
                    e.addSuppressed(SqliteErrors.connectionFailure(cleanup));
                }

                throw e;
            }
        } catch (SQLException e) {
            throw SqliteErrors.connectionFailure(e);
        }
    }

    private static String jdbcUrl(String location, boolean readOnly) {
        if (location == null || location.isBlank()) {
            throw new InvalidInputException("Укажите путь к SQLite или :memory:");
        }

        if (location.equals(MEMORY_LOCATION)) {
            if (readOnly) {
                throw new InvalidInputException("База в памяти требует доступа на запись");
            }

            return JDBC_PREFIX + MEMORY_LOCATION;
        }

        try {
            return JDBC_PREFIX + Path.of(location).toAbsolutePath().normalize().toUri().toASCIIString();
        } catch (InvalidPathException e) {
            throw new InvalidInputException("Некорректный путь к базе").withCause(e);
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

        throw new InvalidInputException("Укажите неотрицательное целое для busyTimeoutMs");
    }
}
