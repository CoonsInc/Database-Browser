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
    var preparation = schema.prepareCreateTable(table);
    // Показать preparation.preview() и продолжить после подтверждения.
    preparation.planId().ifPresent(schema::applyChange);

    var sql = db.sql();
    var operation = sql.newOperationId();
    var result = sql.execute(operation, "SELECT id FROM items", SqlOptions.defaults(100), () -> false);
    var csv = new CsvService(new CsvFiles());
    csv.exportSelectedBatch(Path.of("result.csv"), result.columns(), result.firstBatch(), () -> false);
    result.resultId().ifPresent(sql::closeResult);

    var preview = schema.previewDdl();
    schema.saveDdlPreview(Path.of("schema.sql"), preview);
}
```

Следующую порцию можно получить через `fetchRows(resultId, size, cancelled)`.
Вызов `cancel(operation)` из другого потока останавливает выполнение или текущую догрузку.
Для `explain` резервируется отдельный идентификатор операции.

Чтобы выгрузить непрочитанные строки, передайте
`sql.remainingRows(resultId)` в `csv.export(path, cursor, CsvOptions.defaults(), cancelled)`.
В этом вызове `CsvService` берёт на себя закрытие курсора.
