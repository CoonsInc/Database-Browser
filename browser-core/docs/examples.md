# Примеры вызовов

В приложении операции с базой и файлами выполняются в фоновой задаче.
Пример использует адаптер SQLite, зарегистрированный в `browser-app`. Предполагается, что
в `local.db` ещё нет таблицы `items`.

```java
var adapters = Map.of(SqliteAdapterFactory.ID, new SqliteAdapterFactory());
try (var browser = new ConnectionService(adapters, new LocalTextFiles());
     var db = browser.open("sqlite", "Работа", List.of(new ConnectionValue("location", "local.db")))) {
    var schema = db.schema();
    var type = db.vocabulary().availableTypes().get(0);
    var table = new Table("items", List.of(new Column("id", type, false, null)),
        List.of(), List.of(), List.of(), null);
    var draft = schema.prepareCreateTable(table);
    // Показать draft.ddl() и продолжить после подтверждения.
    if (draft.blocked()) {
        throw new IllegalStateException(String.join("\n", draft.errors()));
    }
    schema.applyChange(draft);

    var csv = new CsvService(new CsvFiles());
    try (var cursor = db.sql().execute("SELECT id FROM items", Duration.ofSeconds(30))) {
        csv.exportSelectedBatch(Path.of("result.csv"), cursor.columns(), cursor.fetch(100));
    }

    var ddl = schema.exportDdl();
    if (!ddl.isBlank()) {
        schema.saveDdl(Path.of("schema.sql"), ddl);
    }
}
```

Следующую порцию можно получить через `cursor.fetch(size)`.
Для отмены SQL, чтения порции или EXPLAIN прерывается поток, в котором
выполняется операция. Файловый экспорт отменяется тем же способом.

Чтобы выгрузить непрочитанные строки, передайте открытый курсор в
`csv.export(path, cursor, CsvOptions.defaults())`. В этом вызове
`CsvService` берёт на себя закрытие курсора.
