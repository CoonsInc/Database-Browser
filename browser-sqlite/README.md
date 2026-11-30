# browser-sqlite

SQLite-адаптер для `browser-core`. Регистрируется через `new SqliteAdapterProvider()` в `BrowserSessions`. Каждая сессия открывает отдельное JDBC-подключение.

## Настройки подключения

`Settings<SqliteOptions>` содержит настройки SQLite. `SqliteOptions.file(path)` открывает
файл в режиме записи с ожиданием блокировки до 3000 мс. Отсутствующий файл в этом режиме
создаётся. `SqliteOptions.inMemory()` задаёт отдельную базу в памяти. Конструктор
`SqliteOptions(location, readOnly, busyTimeoutMs)` позволяет явно задать режим чтения и время
ожидания. `location` содержит путь или `:memory:`.

Идентификатор адаптера доступен как `SqliteAdapterProvider.ID`. Проверка внешних ключей включена при открытии подключения.

## Первый рабочий путь

```java
var connectionOptions = SqliteOptions.file(Path.of("local.sqlite"));
var settings = new Settings<>(SqliteAdapterProvider.ID, "Моя база", connectionOptions);
try (var connections = new BrowserSessions(List.of(new SqliteAdapterProvider()), textFiles);
     var db = connections.open(settings)) {
    var sql = db.sql();
    var snapshot = db.schema().readSchema();
    var options = new SqlOptions(ExecutionMode.SINGLE_STATEMENT,
        TransactionPolicy.AUTOCOMMIT, 100, Duration.ZERO);
    var request = new SqlRequest(sql.newOperationId(),
        "SELECT name FROM sqlite_schema WHERE type = ? ORDER BY name",
        List.of(new SqlParameter(1, Optional.empty(), new TextValue("table"))), options);
    var result = sql.execute(request);
    // result.firstBatch() содержит первую порцию строк.
}
```

Для дерева объектов `db.schema().readSchema()` возвращает таблицы, колонки, ключи, индексы, представления и триггеры. Исходный DDL доступен в `Definition.originalSql()`. Выражения `CHECK` и индексов сохраняются в исходном DDL. Зависимости из тел представлений и триггеров пока не разбираются.

`sql.fetchRows` читает следующие порции по `ResultId`. При закрытии вкладки вызовите `closeResult`. Запрос выполняется одной командой в режиме `AUTOCOMMIT`. Отмена относится к текущей операции. Таймаут применяется отдельно к выполнению и каждой порции. Ожидание блокировки ограничивает настройка `busyTimeoutMs`. Целые числа передаются точно в диапазоне `INTEGER`, остальные числа приводятся к `REAL`. Даты и время передаются как ISO-текст.

Структурированные изменения схемы с предпросмотром, порт `EXPLAIN` и экспорт DDL относятся к следующим этапам. DDL можно выполнить командой через `sql.execute(request)`.

Интеграционные тесты из корня проекта: `./gradlew :browser-sqlite:test`.
