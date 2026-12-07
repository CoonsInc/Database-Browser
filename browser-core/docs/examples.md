# Примеры вызовов

JavaFX выполняет обращения к ядру в фоновой задаче. Пример использует SQLite,
зарегистрированный в `browser-app`.

```java
var adapters = Map.of(SqliteAdapterFactory.ID, new SqliteAdapterFactory());
try (var browser = new ConnectionService(adapters, new LocalTextFiles());
     var db = browser.open("sqlite", "Работа", List.of(new ConnectionValue("location", "local.db")))) {
    var schema = db.schema();
    var type = schema.availableTypes().get(0);
    var table = new Table("items", List.of(new Column("id", type, false, null)),
        List.of(), List.of(), List.of(), null);
    var draft = schema.prepareCreateTable(table);
    // Показать draft.ddl() и продолжить после подтверждения.
    if (!draft.blocked()) {
        schema.applyChange(draft);
    }

    var csv = new CsvService(new CsvFiles());
    try (var cursor = db.sql().execute("SELECT id FROM items", Duration.ofSeconds(30))) {
        csv.exportSelectedBatch(Path.of("result.csv"), cursor.columns(), cursor.fetch(100), () -> false);
    }

    var ddl = schema.exportDdl();
    if (!ddl.isBlank()) {
        schema.saveDdl(Path.of("schema.sql"), ddl);
    }
}
```

Следующую порцию можно получить через `cursor.fetch(size)`.
Для отмены SQL, чтения порции или EXPLAIN прерывается поток, в котором
выполняется операция. Файловый экспорт принимает отдельный сигнал отмены.

Чтобы выгрузить непрочитанные строки, передайте открытый курсор в
`csv.export(path, cursor, CsvOptions.defaults(), cancelled)`. В этом вызове
`CsvService` берёт на себя закрытие курсора.
