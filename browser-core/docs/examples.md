# Примеры

Пример использует адаптер с поддержкой изменения схемы и экспорта DDL.
Блокирующие операции UI запускает в фоновой задаче.

```java
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.databasebrowser.core.application.CsvService;
import org.databasebrowser.core.application.session.BrowserSessions;
import org.databasebrowser.core.domain.change.request.CreateTable;
import org.databasebrowser.core.domain.connection.ConnectionOptions;
import org.databasebrowser.core.domain.connection.Settings;
import org.databasebrowser.core.domain.export.*;
import org.databasebrowser.core.domain.id.ObjectId;
import org.databasebrowser.core.domain.schema.*;
import org.databasebrowser.core.domain.schema.constraint.PrimaryKey;
import org.databasebrowser.core.domain.sql.ExecutionMode;
import org.databasebrowser.core.domain.sql.SqlOptions;
import org.databasebrowser.core.domain.sql.SqlRequest;
import org.databasebrowser.core.domain.sql.TransactionPolicy;
import org.databasebrowser.core.port.AdapterProvider;
import org.databasebrowser.core.port.CsvExportPort;
import org.databasebrowser.core.port.TextFilePort;

// Компоненты запуска передают готовые адаптеры.
<T extends ConnectionOptions> void example(AdapterProvider<T> provider, T connectionOptions,
    TextFilePort textFiles, CsvExportPort csvWriter) {
    try (var sessions = new BrowserSessions(List.of(provider), textFiles);
         var connection = sessions.open(new Settings<>(provider.id(), "Local", connectionOptions))) {
        var sql = connection.sql();
        var schema = connection.schema();
        var id = connection.session().id();
        var csv = new CsvService(csvWriter);

        Column column = new Column("id",
                new DataType("INTEGER", List.of(), Optional.empty(), true),
                false, Optional.empty(), Map.of());
        Table table = new Table(new ObjectId(id, "new:items"),
                new QualifiedName(Optional.empty(), Optional.empty(), "items"),
                List.of(column), List.of(new PrimaryKey(Optional.empty(), List.of("id"))),
                new Definition(Optional.empty(), Map.of(), true));
        var preview = schema.prepareChange(new CreateTable(table));
        // Показать план. Продолжить после подтверждения пользователя.
        if (preview.plan().isPresent() && preview.plan().get().applicable()) {
            var shown = preview.plan().get();
            var result = schema.applyChange(shown.id());
            // При CONFLICT показать причину и предложить новый план.
        }

        var operation = sql.newOperationId();
        // Идентификатор нужен кнопке отмены.
        var execution = sql.execute(new SqlRequest(operation,
                "SELECT * FROM items", List.of(),
                new SqlOptions(ExecutionMode.SINGLE_STATEMENT,
                        TransactionPolicy.AUTOCOMMIT, 100, Duration.ofSeconds(30))));
        execution.result().ifPresent(result -> {
            try {
                var batch = execution.firstBatch();
                while (!batch.complete()) {
                    batch = sql.fetchRows(result, 100);
                }
            } finally {
                sql.closeResult(result);
            }
        });
        var ddl = schema.previewDdl(
                new DdlOptions(true, Set.of(), DependencyPolicy.INCLUDE));
        // После выбора файла сохраняем показанный текст.
        schema.saveDdlPreview(ddl, new Target("schema.sql"),
                new TextOptions(java.nio.charset.StandardCharsets.UTF_8, false));

        // Экспортируем выбранную порцию.
        RowSource source = CsvService.selectedBatch(execution.columns(), execution.firstBatch());
        csv.export(source, RowScope.SELECTED_BATCH,
                new Target("batch.csv"),
                new CsvOptions(true, ',', java.nio.charset.StandardCharsets.UTF_8,
                        "NULL", Escaping.MINIMAL, 100), () -> false);
    }
}
```

Отмена из другого фонового действия: `sql.cancel(operationId)`.
Тот же ID нельзя передать в новый execute; для нового запуска нужен newOperationId().
Для передачи оставшегося курсора:

```java
RowSource remaining = sql.remainingRows(resultId);
csvService.export(remaining, RowScope.REMAINING, target, csvOptions, cancellation);
// CsvService закрыл источник и результат.
```

Ошибка формы: обработать `Preparation.problems()` и подсветить `Problem.path()`.
Ошибка операции: перехватить `CoreException`, обработать `code()`, показать
безопасное message и при необходимости diagnostic(). Не выполнять автоматический retry.
На завершении приложения вызвать sessions.close() в рабочем потоке и показать ошибки
закрытия; UI не должен считать смену статуса в core откатом SQL.
