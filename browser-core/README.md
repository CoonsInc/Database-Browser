# browser-core

Модели схемы, подключения и SQL-выполнения. Один тип — один файл. Без сессий и ID.

## Пакеты

- `domain` — корневые модели: `ChangePlan`, `Column`, `Constraint`, `Database`, `DataType`, `DdlOperation`, `Index`, `Schema`, `Table`, `Trigger`, `View`.
- `domain.columns` — `ColumnValue`, `DefaultValue`, `GeneratedMode`, `GeneratedValue`.
- `domain.connections` — `ConnectionParam`, `ConnectionParamType`, `ConnectionValue`.
- `domain.constraints` — `ColumnsDetail`, `ConstraintDetail`, `ConstraintKind`, `ExpressionDetail`, `OtherDetail`, `ReferenceDetail`.
- `domain.sql` — `PlanNode`, `PlanNodeType`, `Row`, `SqlBatch`, `SqlCursor`.
- `domain.triggers` — `TriggerEvent`, `TriggerTiming`.
- `port` — `AdapterFactory`, `AdapterProvider`, `Connection`, `CsvExporter`, `DdlExporter`, `QueryPlanReader`, `SchemaChange`, `SchemaReader`, `SqlExecutor`.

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

Nullable-значения помечены `org.jspecify.annotations.Nullable`. Зависимость `org.jspecify:jspecify:1.0.0` подключена через `api`. `@NullMarked` не используется, аннотации работают как документация и подсказка анализаторам.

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

## Порты ядра

- `SchemaChange.plan(Database current, Database target)` готовит `ChangePlan`. План содержит `DdlOperation`: DDL-запрос, его `warnings` и `errors`. `blocked()` истинно, если у какой-либо операции есть `errors`. Адаптер заполняет диагностику, UI только показывает её.
- `error` — операцию нельзя применять. `warning` — применить можно, но с последствием, которое подтверждает пользователь.
- `apply(ChangePlan)` применяет план и повторно проверяет `blocked()`. Ошибки выполнения — через исключения.
- `DdlExporter.export(Database)` отдаёт полный DDL-скрипт схемы.
- `QueryPlanReader.explain(String sql, Object... parameters)` возвращает корневые `PlanNode`. Узел хранит `type` (`PlanNodeType`), таблицу, индекс, условие, примечание, `raw` и `children`. `type` — нормализованный тег для UI. `raw` — исходная строка адаптера, если данных нет, адаптер кладёт `""`. Дерево уже вложено, `parentId` не нужен.
- `CsvExporter.export(SqlCursor cursor, Path target)` пишет результат в CSV. Владелец курсора — вызывающая сторона.
- `AdapterProvider` отдаёт БД-порты: `schema()`, `sql()`, `schemaChange()`, `ddlExporter()`, `queryPlans()`. `CsvExporter` не входит в провайдер: это файловая инфраструктура.

## SQL execution

- `SqlExecutor.query(String sql, Object... parameters)` возвращает `SqlCursor`, никогда не `null`.
- Для `SELECT` адаптер возвращает курсор поверх `ResultSet`.
- Для `DDL` / `INSERT` / `UPDATE` / `DELETE` адаптер возвращает пустой курсор. Его `fetch(size)` отдаёт `SqlBatch(List.of(), true)`.
- `SqlCursor.columns()` — имена колонок. Для пустого курсора список пуст.
- `SqlBatch.complete = false` — ещё есть строки. `complete = true` — результат закончен.
- `SqlCursor.rowsFetched()` — сколько строк уже прочитано. Для `SELECT` растёт по мере `fetch()`; полное число строк известно только при `complete`.
- `SqlCursor.rowsAffected()` — число строк, изменённых `INSERT`, `UPDATE` или `DELETE`. Для `SELECT` равно `0`.
- `SqlCursor.elapsed()` — время выполнения. Отдельный `QueryStats` не завожу.
- `SqlCursor.cancel()` — запрос на остановку.
- Курсор закрывается через `try-with-resources`.
- Успех или ошибка запроса определяется исключениями.
- `SqlResult` и отдельный `execute()` не используются.
- `Row` и `SqlBatch` используют `List`, не массивы. `Row.values()` допускает `null`: это SQL `NULL`.
- `Row.toString()` использует `List.toString()`. Для простых значений даёт `[1, text, null]`, но не является форматом для UI.
- UI форматирует значения `Row` по runtime-типу: `null` как `NULL`, `byte[]` как hex, base64 или размер, `Temporal` как ISO, остальное через `String.valueOf`.
- Для BLOB адаптер может класть `ByteBuffer` или base64-строку вместо `byte[]`, если важно сравнение через `equals`. Форматтера в core нет.

## Не добавляем сейчас

- `Definition` — исходный DDL как модель. Если понадобится показ raw SQL, добавим строку в нужную модель.
- `generatedKey` — результат `last_insert_rowid()` после `INSERT`. Это не `GENERATED`-колонка.
- `QualifiedName` — владелец задаётся структурой `Database`, `Schema`, `Table`.
- `CoreException` — пока хватает runtime-исключений адаптера.

## DDL

- Универсальный DDL строится из модели: адаптер выбирает кавычки, имена типов, autoincrement, синтаксис `DEFAULT` / `GENERATED`, FK actions, partial index, trigger body и квалификацию схемы.
- Сахар `email TEXT UNIQUE` и `UNIQUE(email)` семантически равны. Потеря `ON CONFLICT`, `COLLATE`, порядка колонок в `UNIQUE(a, b)` или `INTEGER PRIMARY KEY AUTOINCREMENT` меняет поведение.
- `ALTER TABLE ADD COLUMN ... UNIQUE` в SQLite не работает. Для уникальной новой колонки нужна пересборка таблицы.

## Правила реализации

- Один тип — один файл. Вложенные `class`, `record`, `interface`, `enum` запрещены.
- Только необходимые типы. Обёртки над ID, сессии, `OperationId`, `ResultId`, `AdapterId` не завожу. `QueryPlan` как обёртку над списком удалил.
- Usecases и `SessionScope` в core не возвращаю. Один порт — одна ответственность.
- Классы и методы маленькие. Один уровень абстракции на метод. Универсальные «мастер-сервисы» не завожу.
- Строки только для открытых значений: SQL, DDL, выражения, имена объектов, `raw`. Для закрытых наборов — `enum`. Для диалектных наборов — интерфейс.
- `sealed` не применяю к типам, чьи реализации живут в адаптере: core не может зависеть от адаптера. Для таких типов используется открытый интерфейс в core.
- UI не делает `instanceof` над адаптерными типами. Он работает только с методами интерфейса.
- Nullable только через `org.jspecify.annotations.Nullable`. `@NullMarked` не использую.
- Коммиты и push — только по явной просьбе.

## Интерфейсы в domain

Часть домена намеренно отдана адаптерам. core задаёт контракт, адаптер даёт конкретные значения.

Сейчас так устроены:

- `DataType.name()`;
- `ConstraintKind.type()`;
- `TriggerTiming.type()`;
- `TriggerEvent.type()` и `columns()`;
- `GeneratedMode.type()`.

Закрытые наборы остаются `enum` в core: `PlanNodeType`, `ConnectionParamType`.

Планируемое расширение контракта: адаптер обязан отдавать доступные варианты домена через `available...()`-методы: типы данных, виды ограничений, типы триггеров, режимы `GENERATED`. UI строит выпадающие списки из этих значений и не хардкодит SQLite или Postgres.

Можешь предложить альтернативу если будет лучше/проще по твоему мнению

## Текущие решения

- `AdapterFactory.availableParams()` и `AdapterFactory.connect(List<ConnectionValue>)`. Имя `getAvaiableParams()` не используется.
- `AdapterProvider` отдаёт `schema()`, `sql()`, `schemaChange()`, `ddlExporter()`, `queryPlans()`, `close()`. `CsvExporter` в провайдер не входит: это файловая инфраструктура.
- `SqlExecutor.query(String, Object...)` возвращает `SqlCursor`, никогда не `null`. Отдельного `SqlResult` и `execute()` нет.
- `SqlCursor` хранит `columns()`, `fetch(int)`, `rowsFetched()`, `rowsAffected()`, `elapsed()`, `cancel()`, `close()`. Отдельный `QueryStats` не завожу.
- `Row.values()` — `List<@Nullable Object>`. `null` означает SQL `NULL`. `Row.toString()` не является форматом UI. UI форматирует значения по runtime-типу.
- `Constraint` — `(@Nullable String name, ConstraintKind kind, ConstraintDetail detail)`. `UNIQUE` остаётся `Constraint`, не полем `Column`.
- `Index.terms` — готовая строка от адаптера. Core ничего не кавычит.
- DDL строится из модели, адаптер выбирает диалект.
- `ChangePlan` содержит `List<DdlOperation>`. У каждой операции свои `warnings` и `errors`. `blocked()` вычисляется из `errors`. Диагностику пишет адаптер, UI только показывает.
- `QueryPlanReader.explain(...)` возвращает `List<PlanNode>`. `PlanNode` хранит `PlanNodeType type`, таблицу, индекс, условие, `note`, `raw` и `children`. Дерево вложенное, `parentId` не нужен.

## План работ

Этапы не начинать без подтверждения. Каждый этап: план → подтверждение → код.

1. Read-only: посмотреть старый core и старый SQLite-адаптер. Результат — карта «было → стало» и список ошибок старого.
2. Предложить точечный план доработки нового core. Отдельно показать, какие `available...()`-методы адаптер обязан дать для UI. После подтверждения — менять core.
3. Предложить новую структуру папок `domain`. Зафиксировать до этапа 4. После подтверждения — переложить файлы.
4. (Низкоприоритетная задача, интерфейсы важны, сама реализация пока нет) Написать IO-модуль: реализация `CsvExporter` и файловые порты. Без отдельного `TextFilePort`, если хватает одного CSV-экспорта.
5. Написать SQLite-адаптер на финальном core. Реализовать все порты и все адаптерные типы.
6. Написать app-модуль: точка входа и статическая фабрика с неизменяемой `Map<String, AdapterFactory>`.
7. Написать UI-модуль и подключить его в app. UI зависит только от core и адаптерных интерфейсов, не от SQLite-классов.

Проверка: `./gradlew :browser-core:compileJava :browser-core:test`.
