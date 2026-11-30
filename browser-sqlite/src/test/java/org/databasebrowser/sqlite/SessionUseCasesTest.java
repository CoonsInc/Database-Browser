package org.databasebrowser.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import org.databasebrowser.core.application.session.BrowserSessions;
import org.databasebrowser.core.application.sql.SqlService;
import org.databasebrowser.core.domain.connection.Settings;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.databasebrowser.core.domain.sql.CancelResult;
import org.databasebrowser.core.domain.sql.ExecutionMode;
import org.databasebrowser.core.domain.sql.SqlOptions;
import org.databasebrowser.core.domain.sql.SqlRequest;
import org.databasebrowser.core.domain.sql.TransactionPolicy;
import org.databasebrowser.core.domain.sql.value.NumberValue;
import org.junit.jupiter.api.Test;

/** Проверяет привязанные операции через настоящий SQLite. */
class SessionUseCasesTest {
    private static final SqlOptions OPTIONS =
        new SqlOptions(ExecutionMode.SINGLE_STATEMENT, TransactionPolicy.AUTOCOMMIT, 1, Duration.ZERO);

    @Test
    void routesSqlAndSchemaToTheOpenedConnection() {
        try (var browser = browser();
             var shop = browser.open(inMemory("Магазин"));
             var demo = browser.open(inMemory("Демо"))) {
            SqlService shopSql = shop.sql();
            SqlService demoSql = demo.sql();
            shopSql.execute(request(shopSql, "CREATE TABLE orders (amount INTEGER)"));
            shopSql.execute(request(shopSql, "INSERT INTO orders VALUES (100), (200)"));

            var snapshot = shop.schema().readSchema();
            assertEquals(shop.session().id(), snapshot.session());
            assertEquals("orders", snapshot.objects().get(0).name().name());
            assertTrue(demo.schema().readSchema().objects().isEmpty());

            var execution = shopSql.execute(request(shopSql, "SELECT amount FROM orders ORDER BY amount"));
            var result = execution.result().orElseThrow();
            assertEquals(ErrorCode.WRONG_SESSION,
                assertThrows(CoreException.class, () -> demoSql.fetchRows(result, 1)).code());
            assertEquals(new NumberValue(BigDecimal.valueOf(200)),
                shopSql.fetchRows(result, 1).rows().get(0).values().get(0));
            shopSql.closeResult(result);
            assertTrue(shop.checkConnection());

            shop.close();
            assertEquals(List.of(demo.session()), browser.list());
            assertEquals(ErrorCode.UNKNOWN_SESSION,
                assertThrows(CoreException.class, shop.schema()::readSchema).code());
            assertTrue(demo.checkConnection());
        }
    }

    @Test
    void reservesCancellationForTheSessionThatIssuedTheOperationId() {
        try (var browser = browser();
             var shop = browser.open(inMemory("Магазин"));
             var demo = browser.open(inMemory("Демо"))) {
            SqlService shopSql = shop.sql();
            var request = request(shopSql, "CREATE TABLE cancelled (value)");

            assertEquals(ErrorCode.WRONG_SESSION, assertThrows(CoreException.class,
                () -> demo.sql().cancel(request.operationId())).code());
            assertEquals(ErrorCode.WRONG_SESSION, assertThrows(CoreException.class,
                () -> demo.sql().execute(request)).code());
            assertEquals(CancelResult.REQUESTED, shopSql.cancel(request.operationId()));
            assertEquals(ErrorCode.CANCELLED,
                assertThrows(CoreException.class, () -> shopSql.execute(request)).code());
            assertTrue(shop.schema().readSchema().objects().isEmpty());
        }
    }

    private static BrowserSessions browser() {
        return new BrowserSessions(List.of(new SqliteAdapterProvider()), (target, text, options) -> {
            throw new AssertionError("Запись файлов не используется в этом тесте");
        });
    }

    private static Settings<SqliteOptions> inMemory(String name) {
        return new Settings<>(SqliteAdapterProvider.ID, name, SqliteOptions.inMemory());
    }

    private static SqlRequest request(SqlService sql, String statement) {
        return new SqlRequest(sql.newOperationId(), statement, List.of(), OPTIONS);
    }
}
