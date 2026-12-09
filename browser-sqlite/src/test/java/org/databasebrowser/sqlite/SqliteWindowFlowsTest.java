package org.databasebrowser.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.databasebrowser.core.application.services.ConnectionService;
import org.databasebrowser.core.domain.connections.ConnectionParam;
import org.databasebrowser.core.domain.connections.ConnectionValue;
import org.databasebrowser.core.domain.error.ConnectionException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.SessionClosedException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SqliteWindowFlowsTest {
    @TempDir
    Path folder;

    @Test
    void opensFileAndReadOnlyConnectionAndReleasesThemOnShutdown() throws Exception {
        Path path = folder.resolve("проект #2026%.sqlite");
        var location = new ConnectionValue("location", path.toString());
        var browser = new ConnectionService(Map.of(SqliteAdapterFactory.ID, new SqliteAdapterFactory()),
            (target, text) -> {});

        try (browser) {
            assertEquals(List.of("location", "readOnly", "busyTimeoutMs"), browser
                .availableParams("sqlite").stream().map(ConnectionParam::name).toList());
            try (var connection = browser.open("sqlite", "Работа", List.of(location))) {
                assertTrue(connection.checkConnection());
                assertFalse(connection.readOnly());
            }
            var readOnly = browser.open("sqlite", "Просмотр", List.of(location,
                new ConnectionValue("readOnly", "true")));
            assertTrue(readOnly.checkConnection());
            assertTrue(readOnly.readOnly());

            browser.close();
            assertTrue(readOnly.isClosed());
            assertThrows(SessionClosedException.class, readOnly::checkConnection);
        }

        Files.delete(path);
    }

    @Test
    void opensInMemoryAndRejectsInvalidOptions() {
        var factory = new SqliteAdapterFactory();
        var memory = new ConnectionValue("location", ":memory:");

        try (var connection = factory.connect(List.of(memory, new ConnectionValue("busyTimeoutMs", "0")))) {
            assertTrue(connection.checkConnection());
        }

        assertThrows(InvalidInputException.class, () -> factory.connect(List.of()));
        assertThrows(InvalidInputException.class,
            () -> factory.connect(List.of(memory, new ConnectionValue("busyTimeoutMs", "-1"))));
        assertThrows(InvalidInputException.class,
            () -> factory.connect(List.of(memory, new ConnectionValue("readOnly", "true"))));
    }

    @Test
    void readOnlyConnectionDoesNotCreateMissingDatabase() {
        var factory = new SqliteAdapterFactory();
        Path path = folder.resolve("missing.sqlite");

        assertThrows(ConnectionException.class, () -> factory.connect(List.of(
            new ConnectionValue("location", path.toString()), new ConnectionValue("readOnly", "true"))));
        assertFalse(Files.exists(path));
    }
}
