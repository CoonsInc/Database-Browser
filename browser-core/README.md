# browser-core

Модели схемы, подключения и SQL-выполнения. Один тип — один файл. Без сессий, ID и CSV.

## Пакеты

- `domain` — корневые модели: `Column`, `Constraint`, `Database`, `DataType`, `Index`, `Schema`, `Table`, `Trigger`, `View`.
- `domain.columns` — `ColumnValue`, `DefaultValue`, `GeneratedMode`, `GeneratedValue`.
- `domain.connections` — `ConnectionParam`, `ConnectionParamType`, `ConnectionValue`.
- `domain.constraints` — `ColumnsDetail`, `ConstraintDetail`, `ConstraintKind`, `ExpressionDetail`, `OtherDetail`, `ReferenceDetail`.
- `domain.sql` — `Row`, `SqlBatch`, `SqlCursor`.
- `domain.triggers` — `TriggerEvent`, `TriggerTiming`.
- `port` — `AdapterFactory`, `AdapterProvider`, `Connection`, `SchemaReader`, `SqlExecutor`.

## Схема

- `DataType` — интерфейс в core: `String name()`. Реализации типов живут в адаптерах.
- `Column` — `name`, `type`, `nullable`, `value`. `value` может быть `null`: нет `DEFAULT` и нет `GENERATED`.
- `ColumnValue` — sealed interface: `DefaultValue` или `GeneratedValue`. Оба хранят `expression`.
- `GeneratedMode` — интерфейс в core: `String type()`. Реализации (`STORED`, `VIRTUAL`, `PERSISTED` и другие) живут в адаптерах.
- `ConstraintKind` — интерфейс в core: `String type()`. Enum и `label` не завёл.
- `ConstraintDetail` — маркер-интерфейс в core. Подтипы: `ColumnsDetail`, `ExpressionDetail`, `ReferenceDetail`, `OtherDetail`. `ConstraintDetailType` удалён: UI определяет оформление через `instanceof`.
- `Constraint` — record: `name`, `kind`, `detail`. `name` может быть `null` для безымянных ограничений. Конкретные реализации и фабрики — в адаптерах. Фабрика гарантирует, что каждому `kind` соответствует нужный `detail`.
- `UNIQUE` — `Constraint`, не поле `Column`. `UNIQUE(a, b)` не помещается в одну колонку. `Column.unique` не завёл. Рендерер может выдавать inline-сахар для одной колонки: `email TEXT UNIQUE`. Table-level форма `UNIQUE(email)` семантически равна.
- `Trigger` и `Index` — свойства `Table`. `Trigger` также свойство `View`: `INSTEAD OF`-триггеры в SQLite висят на view.
- `TriggerTiming` и `TriggerEvent` — интерфейсы в core, реализации в адаптерах. У `TriggerEvent` есть `columns()` для `UPDATE OF`.
- Тело триггера — одна строка `body`. `WHEN` — отдельное поле `whenExpression`, может быть `null`.
- `Index` — `name`, `terms`, `unique`, `predicate`. `terms` — готовая строка от адаптера, например `created_at DESC NULLS LAST, lower(email) COLLATE NOCASE`. Core ничего не кавычит. `predicate = null` означает отсутствие `WHERE`.
- `Database` — `List<Schema>`. Имени базы нет: у SQLite in-memory имени нет, у файла имя — параметр подключения, у PostgreSQL — свойство соединения.

## Nullable-поля

Строки, которые могут быть `null`:

- `Constraint.name` — безымянное ограничение.
- `Trigger.whenExpression` — триггер без `WHEN`.
- `Index.predicate` — индекс без `WHERE`.

Нестроковые nullable-поля:

- `Column.value` — `null`, если колонка без `DEFAULT` и `GENERATED`.
- Элементы `Row.values()` — `null` означает SQL `NULL`.

Все остальные `String`-поля обязательны и непустые: имена `Column`, `Table`, `Schema`, `View`, `Trigger`, `Index`, `ConnectionParam`, `ConnectionValue`; `DataType.name()`, `ConstraintKind.type()`, `TriggerTiming.type()`, `TriggerEvent.type()`, `GeneratedMode.type()`; `View.query`, `Trigger.body`, `DefaultValue.expression`, `GeneratedValue.expression`. `ConnectionValue.value` может быть пустой строкой, но не `null`.

## Подключение

- `AdapterFactory.availableParams()` отдаёт форму подключения до создания соединения.
- `AdapterFactory.connect(List<ConnectionValue>)` создаёт `AdapterProvider`.
- `Connection` — внутренний порт адаптера. Он не отдаётся наружу как обычный порт.
- `AdapterProvider` держит `Connection`, `SchemaReader` и `SqlExecutor`. `close()` вызывается только на провайдере и закрывает соединение.
- `SchemaReader` не имеет `close()`.

Исходная идея была `addParam(String, Object)`, `getAvaiableParams()` и `ports connect()`. Финальный API: `availableParams()` и `connect(List<ConnectionValue>)`. Опечатку `getAvaiableParams` в API не закрепили.

`ConnectionParamType` пока содержит `STRING` и `PATH`. `ConnectionParam.secret` помечает пароль или токен: UI скрывает такое поле и не пишет его в логи.

## SQL execution

- `SqlExecutor.query(String sql, Object... parameters)` возвращает `SqlCursor`, никогда не `null`.
- Для `SELECT` адаптер возвращает курсор поверх `ResultSet`.
- Для `DDL` / `INSERT` / `UPDATE` / `DELETE` адаптер возвращает пустой курсор. Его `fetch(size)` отдаёт `SqlBatch(List.of(), true)`.
- `SqlCursor.columns()` — имена колонок. Для пустого курсора список пуст.
- `SqlBatch.complete = false` — ещё есть строки. `complete = true` — результат закончен.
- Курсор закрывается через `try-with-resources`.
- Успех или ошибка запроса определяется исключениями.
- `SqlResult` и отдельный `execute()` не используются.
- `Row` и `SqlBatch` используют `List`, не массивы.

## Не добавляем сейчас

- `Definition` — исходный DDL как модель. Если понадобится показ raw SQL, добавим строку в нужную модель.
- `generatedKey` — результат `last_insert_rowid()` после `INSERT`. Это не `GENERATED`-колонка.
- `QualifiedName` — владелец задаётся структурой `Database`, `Schema`, `Table`.
- `CoreException` — пока хватает runtime-исключений адаптера.

## DDL

- Универсальный DDL строится из модели: адаптер выбирает кавычки, имена типов, autoincrement, синтаксис `DEFAULT` / `GENERATED`, FK actions, partial index, trigger body и квалификацию схемы.
- Сахар `email TEXT UNIQUE` и `UNIQUE(email)` семантически равны. Потеря `ON CONFLICT`, `COLLATE`, порядка колонок в `UNIQUE(a, b)` или `INTEGER PRIMARY KEY AUTOINCREMENT` меняет поведение.
- `ALTER TABLE ADD COLUMN ... UNIQUE` в SQLite не работает. Для уникальной новой колонки нужна пересборка таблицы.

Проверка: `./gradlew :browser-core:compileJava :browser-core:test`.
