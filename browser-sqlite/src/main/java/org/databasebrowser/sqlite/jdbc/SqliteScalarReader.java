package org.databasebrowser.sqlite.jdbc;

import static org.databasebrowser.sqlite.sql.SqliteIdentifiers.quoteIdentifier;
import static org.databasebrowser.sqlite.sql.SqliteIdentifiers.sameIdentifier;

import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

import org.databasebrowser.core.domain.error.BusyTimeoutException;
import org.databasebrowser.core.domain.error.InvalidInputException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.error.SessionClosedException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.sqlite.schema.read.SqliteSchemaCatalog.DatabaseFile;
import org.databasebrowser.sqlite.sql.SqliteIdentifiers;
import org.databasebrowser.sqlite.sql.SqliteTokenizer;
import org.jspecify.annotations.Nullable;
import org.sqlite.JDBC;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteConnection;
import org.sqlite.SQLiteOpenMode;

/** Второй канал чтения. Во время выполнения не захватывает монитор основного соединения. */
final class SqliteScalarReader implements AutoCloseable {
    private final ReentrantLock lock = new ReentrantLock();
    private volatile boolean closed;
    private @Nullable SQLiteConnection reader;
    private List<DatabaseFile> attached = List.of();

    LongSupplier prepare(SQLiteConnection source, List<DatabaseFile> databases, String sql, Duration timeout)
        throws SQLException {
        var files = new ArrayList<DatabaseFile>();
        for (var db : databases) {
            if (db.name().equals("main") && db.file().isEmpty()) {
                throw new UnsupportedFeatureException("Фоновый подсчёт недоступен для базы в памяти");
            }
            if (db.name().equals("temp") || db.file().isEmpty()) {
                rejectLocalReferences(source, db.name(), sql);
            } else {
                files.add(db);
            }
        }
        // В замыкании нет ссылки на исходное подключение.
        var snapshot = List.copyOf(files);
        return () -> read(snapshot, sql, timeout);
    }

    private static void rejectLocalReferences(SQLiteConnection source, String schema, String sql) throws SQLException {
        // Без этой проверки второй запрос может незаметно прочитать одноимённую таблицу main.
        var tokens = SqliteTokenizer.tokens(sql);
        var names = new ArrayList<String>();
        for (int i = 1; i < tokens.size(); i++) {
            var previous = tokens.get(i - 1);
            if (previous.is(".")) {
                if (i < 2 || !sameIdentifier(schema, SqliteIdentifiers.schemaIdentifier(sql, tokens.get(i - 2)))) {
                    continue;
                }
            } else if (!previous.is("FROM") && !previous.is("JOIN") && !previous.is("IN")
                && !previous.is(",") && !previous.is("(")) {
                continue;
            }
            if (!SqliteTokenizer.Token.is(tokens, i + 1, ".")) {
                names.add(SqliteIdentifiers.schemaIdentifier(sql, tokens.get(i)));
            }
        }
        try (var statement = source.createStatement();
             var rows = statement.executeQuery("SELECT name FROM " + quoteIdentifier(schema)
                 + ".sqlite_schema WHERE type IN ('table','view')")) {
            while (rows.next()) {
                String name = rows.getString(1);
                if (names.stream().anyMatch(n -> sameIdentifier(name, n))) {
                    throw new UnsupportedFeatureException("Фоновому запросу недоступен объект " + schema + "." + name);
                }
            }
        }
    }

    private long read(List<DatabaseFile> files, String sql, Duration timeout) {
        long start = System.nanoTime();
        try {
            long wait = timeout.compareTo(Duration.ofNanos(Long.MAX_VALUE)) > 0 ? Long.MAX_VALUE : timeout.toNanos();
            if (!lock.tryLock(wait, TimeUnit.NANOSECONDS)) throw timeout();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OperationCancelledException("Подсчёт отменён").withCause(e);
        }
        try {
            if (closed) throw new SessionClosedException("Подключение закрыто");
            if (reader == null || !attached.equals(files)) {
                if (reader != null) reader.close();
                reader = null;
                reader = open(files, start, timeout);
                attached = files;
            }
            var progress = progress(reader, start, timeout);
            try (progress; var statement = reader.prepareStatement(sql)) {
                if (statement.getParameterMetaData().getParameterCount() != 0) {
                    throw new UnsupportedFeatureException("Для фонового запроса нужны значения параметров");
                }
                try (var rows = statement.executeQuery()) {
                    if (rows.getMetaData().getColumnCount() != 1 || !rows.next()) throw invalidScalar();
                    Object value = rows.getObject(1);
                    if (!(value instanceof Integer || value instanceof Long) || rows.next()) throw invalidScalar();
                    progress.checkStopped();
                    return ((Number) value).longValue();
                }
            } catch (SQLException e) {
                throw progress.failure(e);
            }
        } catch (SQLException e) {
            throw SqliteErrors.sqlFailure(e);
        } finally {
            lock.unlock();
        }
    }

    private SQLiteConnection open(List<DatabaseFile> files, long start, Duration timeout) throws SQLException {
        var config = new SQLiteConfig();
        config.setReadOnly(true);
        config.setOpenMode(SQLiteOpenMode.OPEN_URI);
        var db = JDBC.createConnection("jdbc:sqlite:" + uri(files.getFirst()), config.toProperties());
        try (var progress = progress(db, start, timeout)) {
            for (var file : files) {
                if (file.name().equals("main")) continue;
                progress.checkStopped();
                try (var attach = db.prepareStatement("ATTACH DATABASE ? AS " + quoteIdentifier(file.name()))) {
                    attach.setString(1, uri(file));
                    attach.execute();
                }
            }
            db.getDatabase().exec("PRAGMA query_only=ON", false);
            return db;
        } catch (SQLException | RuntimeException e) {
            try {
                db.close();
            } catch (SQLException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
    }

    private static String uri(DatabaseFile file) {
        return Path.of(file.file()).toUri().toASCIIString() + "?mode=ro";
    }

    private SqliteProgress progress(SQLiteConnection db, long start, Duration timeout) {
        var remaining = timeout.minusNanos(System.nanoTime() - start);
        if (remaining.isNegative() || remaining.isZero()) throw timeout();
        return new SqliteProgress(db, remaining, true, () -> closed);
    }

    private static BusyTimeoutException timeout() {
        return new BusyTimeoutException("Истекло время подсчёта строк", null, null);
    }

    private static InvalidInputException invalidScalar() {
        return new InvalidInputException("Ожидалось одно целое число");
    }

    @Override
    public void close() throws SQLException {
        closed = true; // Обработчик прогресса остановит активный запрос до освобождения lock.
        lock.lock();
        try {
            if (reader != null) reader.close();
            reader = null;
        } finally {
            lock.unlock();
        }
    }
}
