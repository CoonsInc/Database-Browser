package org.databasebrowser.ui;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import org.databasebrowser.core.domain.sql.TransactionState;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TreeItem;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.databasebrowser.core.application.DatabaseServices;
import org.databasebrowser.core.application.schema.Dependencies;
import org.databasebrowser.core.application.services.ConnectionService;
import org.databasebrowser.core.application.services.CsvService;
import org.databasebrowser.core.application.services.SchemaService;
import org.databasebrowser.core.domain.Column;
import org.databasebrowser.core.domain.DataType;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.columns.GeneratedMode;
import org.databasebrowser.core.domain.connections.ConnectionParam;
import org.databasebrowser.core.domain.constraints.ConstraintKind;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.schema.ObjectKind;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;
import org.databasebrowser.ui.common.BackgroundTasks;
import org.databasebrowser.ui.common.Dialogs;
import org.databasebrowser.ui.common.ErrorText;
import org.databasebrowser.ui.connection.ConnectionDialog;
import org.databasebrowser.ui.connection.ConnectionForm;
import org.databasebrowser.ui.connection.OpenedConnection;
import org.databasebrowser.ui.query.QueryPane;
import org.databasebrowser.ui.schema.AddColumnDialog;
import org.databasebrowser.ui.schema.AlterColumnDialog;
import org.databasebrowser.ui.schema.ConstraintEditor;
import org.databasebrowser.ui.schema.CreateIndexDialog;
import org.databasebrowser.ui.schema.CreateTableDialog;
import org.databasebrowser.ui.schema.DdlDialog;
import org.databasebrowser.ui.schema.DropConfirmDialog;
import org.databasebrowser.ui.schema.RenameColumnDialog;
import org.databasebrowser.ui.schema.SchemaChangeFlow;
import org.databasebrowser.ui.schema.SchemaInfoPanel;
import org.databasebrowser.ui.schema.SchemaTree;
import org.databasebrowser.ui.schema.ViewDialog;

public final class MainWindow implements AutoCloseable {
    private final Stage stage;
    private final ConnectionService connections;
    private final CsvService csv;
    private final Label status = new Label("База не подключена");
    private final ProgressIndicator progress = new ProgressIndicator();
    private final SchemaTree schema = new SchemaTree();
    private final SchemaInfoPanel schemaInfo = new SchemaInfoPanel();
    private final ContextMenu schemaContextMenu = new ContextMenu();
    private Database displayedSchema;
    private final BackgroundTasks tasks = new BackgroundTasks(this::showError);
    private final QueryPane query = new QueryPane(tasks, status::setText, this::updateSchemaAfterSql);
    private final SimpleObjectProperty<DatabaseServices> connection = new SimpleObjectProperty<>();
    private final SimpleBooleanProperty createTableAvailable = new SimpleBooleanProperty();

    public MainWindow(Stage stage, ConnectionService connections, CsvService csv) {
        this.stage = stage;
        this.connections = connections;
        this.csv = csv;
    }

    public void show() {
        schema.setOnContextMenuRequested(event -> {
            // Один переиспользуемый экземпляр: повторный show() переставляет меню, а не открывает дубль.
            schemaContextMenu.getItems().setAll(contextMenuItems());
            if (schemaContextMenu.getItems().isEmpty()) {
                schemaContextMenu.hide();
            } else {
                schemaContextMenu.show(schema, event.getScreenX(), event.getScreenY());
            }
            event.consume();
        });
        schema.addEventFilter(MouseEvent.MOUSE_PRESSED, event -> {
            if (event.isPrimaryButtonDown()) {
                schemaContextMenu.hide();
            }
        });

        schema.getSelectionModel().selectedItemProperty().addListener(
            (observable, previous, selected) -> updateSchemaInfo(selected));
        BorderPane schemaArea = new BorderPane(schema);
        schemaArea.setBottom(schemaInfo);

        SplitPane split = new SplitPane(schemaArea, query);
        split.setDividerPositions(0.28);
        BorderPane.setMargin(split, new Insets(10));

        progress.getStyleClass().add("status-progress");
        progress.visibleProperty().bind(tasks.busy());
        progress.managedProperty().bind(progress.visibleProperty());
        HBox statusBar = new HBox(8, progress, status);
        statusBar.getStyleClass().add("status-bar");
        BorderPane.setMargin(statusBar, new Insets(0, 10, 8, 10));

        BorderPane root = new BorderPane(split, menus(), null, statusBar, null);
        stage.setTitle("Database Browser");
        Scene scene = new Scene(root, 1000, 650);
        scene.getStylesheets().add(MainWindow.class.getResource("/styles.css").toExternalForm());
        stage.setScene(scene);
        stage.setMinWidth(690);
        stage.setMinHeight(440);
        query.transactionBar().setHandlers(
            () -> finishTransaction(true), () -> finishTransaction(false), this::changeMode);
        stage.setOnCloseRequest(event -> {
            event.consume();
            requestClose(true);
        });
        stage.show();
    }

    private MenuBar menus() {
        var unavailable = tasks.busy().or(connection.isNull());
        MenuItem open = item("Открыть базу…", this::open);
        open.disableProperty().bind(tasks.busy().or(connection.isNotNull()));
        open.setAccelerator(new KeyCodeCombination(KeyCode.O, KeyCombination.SHORTCUT_DOWN));
        MenuItem disconnect = item("Закрыть подключение", this::disconnect);
        disconnect.disableProperty().bind(unavailable);
        MenuItem ddl = item("Экспорт DDL…", this::exportDdl);
        ddl.disableProperty().bind(unavailable);
        MenuItem csvFile = item("CSV результата запроса…", () -> query.exportCsv(stage, csv));
        csvFile.disableProperty().bind(tasks.busy().or(query.exportAvailable().not()));
        Menu file = new Menu("Файл", null, open, disconnect, new SeparatorMenuItem(), ddl, csvFile,
            new SeparatorMenuItem(), item("Выход", () -> requestClose(true)));

        MenuItem refresh = item("Обновить", this::refresh);
        refresh.disableProperty().bind(unavailable);
        return new MenuBar(file, new Menu("Схема", null, refresh));
    }

    /** Действия контекстного меню, применимые к выбранному узлу дерева. */
    private List<MenuItem> contextMenuItems() {
        SchemaTree.Node node = schema.selectedNode();
        if (node == null || tasks.busy().get()) {
            return List.of();
        }
        if (query.transactionState() == TransactionState.UNKNOWN) return List.of();
        if (query.transactionState() == TransactionState.MANUAL_ACTIVE) {
            return switch (node.kind()) {
                case TABLE, INDEX, VIEW, TRIGGER -> List.of(nodeItem("Показать DDL…", node, this::showDdl));
                default -> List.of();
            };
        }
        return switch (node.kind()) {
            case SCHEMA -> createTableAvailable.get()
                ? List.of(nodeItem("Создать таблицу…", node, target -> newTable(target.schemaName())),
                    nodeItem("Создать представление…", node, this::createView))
                : List.of();
            case TABLES -> createTableAvailable.get()
                ? List.of(nodeItem("Создать таблицу…", node, target -> newTable(target.schemaName())))
                : List.of();
            case TABLE -> List.of(
                nodeItem("Добавить столбец…", node, this::addColumn),
                nodeItem("Создать индекс…", node, this::createIndex),
                nodeItem("Добавить ограничение…", node, this::addConstraint),
                nodeItem("Показать DDL…", node, this::showDdl),
                nodeItem("Удалить таблицу…", node, this::dropTable));
            case COLUMN -> List.of(
                nodeItem("Изменить столбец…", node, this::alterColumn),
                nodeItem("Переименовать столбец…", node, this::renameColumn),
                nodeItem("Удалить столбец…", node, this::dropColumn));
            case INDEX -> List.of(
                nodeItem("Показать DDL…", node, this::showDdl),
                nodeItem("Удалить индекс…", node, this::dropIndex));
            case CONSTRAINT -> List.of(nodeItem("Удалить ограничение…", node, this::dropConstraint));
            case VIEWS -> createTableAvailable.get()
                ? List.of(nodeItem("Создать представление…", node, this::createView))
                : List.of();
            case VIEW -> List.of(
                nodeItem("Изменить представление…", node, this::alterView),
                nodeItem("Показать DDL…", node, this::showDdl),
                nodeItem("Удалить представление…", node, this::dropView));
            case TRIGGER -> List.of(nodeItem("Показать DDL…", node, this::showDdl));
            default -> List.of();
        };
    }

    private MenuItem nodeItem(String label, SchemaTree.Node node, Consumer<SchemaTree.Node> action) {
        MenuItem menuItem = new MenuItem(label);
        menuItem.setOnAction(event -> action.accept(node));
        return menuItem;
    }

    private void open() {
        tasks.submit(this::connectionParameters, parameters ->
            ConnectionDialog.show(stage, parameters).ifPresent(form -> {
                status.setText("Подключение…");
                tasks.submit(() -> open(form), this::showConnection);
            }));
    }

    private Map<String, List<ConnectionParam>> connectionParameters() {
        Map<String, List<ConnectionParam>> byAdapter = new TreeMap<>();
        for (String adapter : connections.availableAdapters()) {
            byAdapter.put(adapter, connections.availableParams(adapter));
        }
        return byAdapter;
    }

    private OpenedConnection open(ConnectionForm form) {
        DatabaseServices opened = connections.open(form.adapter(), form.name(), form.values());
        try {
            return new OpenedConnection(opened, opened.schema().readSchema(), !opened.readOnly());
        } catch (RuntimeException e) {
            try {
                opened.close();
            } catch (RuntimeException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
    }

    private void showConnection(OpenedConnection opened) {
        DatabaseServices current = opened.connection();
        connection.set(current);
        createTableAvailable.set(opened.canCreateTable());
        query.useConnection(current.sql(), opened.canCreateTable() ? current.transactions() : null);
        showSchema(opened.snapshot());
        status.setText(current.adapterName());
        stage.setTitle("Database Browser — " + current.displayName());
    }

    private void changeMode(boolean autoCommit) {
        var tx = connection.get().transactions();
        tasks.submit(() -> {
            tx.setAutoCommit(autoCommit);
            return tx.state();
        }, state -> {
            query.syncTransaction();
            status.setText(autoCommit ? "Автоподтверждение включено" : "Ручная фиксация включена");
        }, this::transactionError);
    }

    private void finishTransaction(boolean commit) {
        if (!commit) {
            var rollback = new ButtonType("Откатить", ButtonBar.ButtonData.OTHER);
            var dialog = new Alert(Alert.AlertType.CONFIRMATION,
                "Все изменения текущей транзакции будут потеряны.", ButtonType.CANCEL, rollback);
            dialog.initOwner(stage);
            dialog.setTitle("Откат транзакции");
            dialog.setHeaderText("Откатить изменения?");
            if (dialog.showAndWait().orElse(ButtonType.CANCEL) != rollback) return;
        }
        var tx = connection.get().transactions();
        tasks.submit(() -> {
            if (commit) tx.commit();
            else tx.rollback();
            return null;
        }, ignored -> {
            query.transactionCompleted();
            status.setText(commit ? "Изменения зафиксированы" : "Транзакция отменена");
        }, this::transactionError);
    }

    private void transactionError(Throwable error) {
        var before = query.transactionState();
        query.syncTransaction();
        if (before == TransactionState.MANUAL_ACTIVE && query.transactionState() == TransactionState.MANUAL_IDLE) {
            query.transactionCompleted();
        }
        showError(error);
    }

    private void disconnect() {
        requestClose(false);
    }

    private void requestClose(boolean exit) {
        if (tasks.busy().get()) {
            status.setText("Дождитесь окончания операции или остановите её перед выходом");
            return;
        }
        var current = connection.get();
        if (current == null) {
            if (exit) Platform.exit();
            return;
        }
        var commit = new ButtonType("Зафиксировать", ButtonBar.ButtonData.YES);
        var rollback = new ButtonType("Откатить", ButtonBar.ButtonData.NO);
        ButtonType choice = null;
        if (query.transactionState() == TransactionState.MANUAL_ACTIVE) {
            var dialog = new Alert(Alert.AlertType.CONFIRMATION,
                "Что сделать с незафиксированными изменениями?", commit, rollback, ButtonType.CANCEL);
            dialog.initOwner(stage);
            dialog.setTitle("Закрытие подключения");
            dialog.setHeaderText("Незавершённая транзакция");
            choice = dialog.showAndWait().orElse(ButtonType.CANCEL);
            if (choice == ButtonType.CANCEL) return;
        }
        boolean save = choice == commit;
        tasks.submit(() -> {
            if (save) current.transactions().commit();
            return current.closeWithReport();
        }, report -> {
            resetConnection();
            if (report.rolledBack()) status.setText("Транзакция отменена. Подключение закрыто");
            if (exit) Platform.exit();
        }, failure -> {
            if (current.isClosing()) {
                if (current.isClosed()) resetConnection();
                showError(failure);
            } else {
                transactionError(failure);
            }
        });
    }

    private void resetConnection() {
        connection.set(null);
        createTableAvailable.set(false);
        query.useConnection(null, null);
        displayedSchema = null;
        schema.clear();
        schemaInfo.clear();
        status.setText("База не подключена");
        stage.setTitle("Database Browser");
    }

    private void refresh() {
        tasks.submit(connection.get().schema()::refreshSchema, this::showSchema);
    }

    private void showSchema(Database snapshot) {
        displayedSchema = snapshot;
        schema.show(connection.get().displayName(), snapshot);
        updateSchemaInfo(schema.getSelectionModel().getSelectedItem());
    }

    /** Панель показывается только для выбранного объекта схемы и скрывается сама при снятии выбора. */
    private void updateSchemaInfo(TreeItem<SchemaTree.Node> selected) {
        if (selected == null || selected.getValue() == null) {
            schemaInfo.clear();
            return;
        }
        schemaInfo.show(selected.getValue(), displayedSchema);
    }

    private void updateSchemaAfterSql() {
        var current = connection.get();
        if (current != null) {
            tasks.submit(current.schema()::readSchema, database -> {
                if (connection.get() == current && database != displayedSchema) {
                    showSchema(database);
                }
            });
        }
    }

    private void exportDdl() {
        var service = connection.get().schema();
        tasks.submit(service::exportDdl, ddl -> saveDdl(service, ddl));
    }

    private void saveDdl(SchemaService service, String ddl) {
        if (ddl.isBlank()) {
            status.setText("Схема пуста");
            return;
        }

        var save = new ButtonType("Сохранить", ButtonBar.ButtonData.OK_DONE);
        if (!Dialogs.preview(stage, "DDL схемы", "", ddl, save)) {
            return;
        }

        Dialogs.saveFile(stage, "Сохранить DDL", "schema.sql", "sql").ifPresent(file ->
            tasks.submit(() -> {
                service.saveDdl(file.toPath(), ddl);
                return null;
            }, ignored -> status.setText("DDL сохранён")));
    }

    /** Таблица создаётся в схеме выбранного узла — в attached-базе так же, как в main. */
    private void newTable(String schemaName) {
        var connection = this.connection.get();
        var service = connection.schema();
        var vocabulary = connection.vocabulary();
        tasks.submit(() -> new VocabularyDraft(vocabulary.availableTypes(), vocabulary.availableConstraintKinds()),
            data -> CreateTableDialog.show(stage, data.types(), data.kinds(), tableColumns(schemaName)).ifPresent(table ->
                SchemaChangeFlow.run(stage, tasks, service, "Создание таблицы · " + schemaName,
                    () -> service.prepareCreateTable(schemaName, table), applied(service))));
    }

    private void addColumn(SchemaTree.Node node) {
        var connection = this.connection.get();
        var service = connection.schema();
        var vocabulary = connection.vocabulary();
        var table = node.table();
        var existing = table.columns().stream().map(Column::name).toList();
        tasks.submit(vocabulary::availableTypes, types -> AddColumnDialog.show(stage, types, existing, table.name())
            .ifPresent(column -> SchemaChangeFlow.run(stage, tasks, service, "Добавление столбца",
                () -> service.prepareAddColumn(node.schemaName(), table.name(), column), applied(service))));
    }

    private void alterColumn(SchemaTree.Node node) {
        var connection = this.connection.get();
        var service = connection.schema();
        var vocabulary = connection.vocabulary();
        var table = node.table();
        var current = node.column();
        record Options(List<DataType> types, List<GeneratedMode> modes) {}
        tasks.submit(() -> new Options(vocabulary.availableTypes(), vocabulary.availableGeneratedModes()),
            options -> AlterColumnDialog.show(stage, options.types(), options.modes(), current, table.name())
            .ifPresent(updated -> SchemaChangeFlow.run(stage, tasks, service, "Изменение столбца",
                () -> service.prepareAlterColumn(node.schemaName(), table.name(), current.name(), updated),
                applied(service))));
    }

    private void renameColumn(SchemaTree.Node node) {
        var service = connection.get().schema();
        var table = node.table();
        var current = node.column();
        RenameColumnDialog.show(stage, current.name()).ifPresent(newName ->
            SchemaChangeFlow.run(stage, tasks, service, "Переименование столбца",
                () -> service.prepareRenameColumn(node.schemaName(), table.name(), current.name(), newName),
                applied(service)));
    }

    private void dropColumn(SchemaTree.Node node) {
        var service = connection.get().schema();
        var table = node.table();
        var column = node.column();
        if (!DropConfirmDialog.confirm(stage,
            "Удалить столбец «" + column.name() + "» из таблицы «" + table.name() + "»?")) {
            return;
        }
        SchemaChangeFlow.run(stage, tasks, service, "Удаление столбца",
            () -> service.prepareDropColumn(node.schemaName(), table.name(), column.name()), applied(service));
    }

    private void dropTable(SchemaTree.Node node) {
        var service = connection.get().schema();
        var schemaName = node.schemaName();
        var table = node.label();
        if (!DropConfirmDialog.confirm(stage, "Удалить таблицу «" + table + "»?")) {
            return;
        }
        SchemaChangeFlow.run(stage, tasks, service, "Удаление таблицы",
            () -> dependencyNotes(service.findDependencies(new SchemaObjectRef(schemaName, ObjectKind.TABLE, table))),
            () -> service.prepareDropTable(schemaName, table), applied(service));
    }

    private void createIndex(SchemaTree.Node node) {
        var service = connection.get().schema();
        var table = node.table();
        var columnNames = table.columns().stream().map(Column::name).toList();
        CreateIndexDialog.show(stage, columnNames, table.name()).ifPresent(index ->
            SchemaChangeFlow.run(stage, tasks, service, "Создание индекса",
                () -> service.prepareCreateIndex(node.schemaName(), table.name(), index), applied(service)));
    }

    private void dropIndex(SchemaTree.Node node) {
        var service = connection.get().schema();
        var index = node.label();
        if (!DropConfirmDialog.confirm(stage, "Удалить индекс «" + index + "»?")) {
            return;
        }
        SchemaChangeFlow.run(stage, tasks, service, "Удаление индекса",
            () -> service.prepareDropIndex(node.schemaName(), index), applied(service));
    }

    private void addConstraint(SchemaTree.Node node) {
        var connection = this.connection.get();
        var service = connection.schema();
        var vocabulary = connection.vocabulary();
        var table = node.table();
        var columnNames = table.columns().stream().map(Column::name).toList();
        tasks.submit(vocabulary::availableConstraintKinds, kinds ->
            ConstraintEditor.show(stage, kinds, columnNames, tableColumns(node.schemaName())).ifPresent(constraint ->
                SchemaChangeFlow.run(stage, tasks, service, "Добавление ограничения",
                    () -> service.prepareAddConstraint(node.schemaName(), table.name(), constraint),
                    applied(service))));
    }

    private void dropConstraint(SchemaTree.Node node) {
        var service = connection.get().schema();
        var table = node.table();
        if (!DropConfirmDialog.confirm(stage,
            "Удалить ограничение «" + node.label() + "» из таблицы «" + table.name() + "»?")) {
            return;
        }
        SchemaChangeFlow.run(stage, tasks, service, "Удаление ограничения",
            () -> service.prepareDropConstraint(node.schemaName(), table, node.constraintIndex()), applied(service));
    }

    private void showDdl(SchemaTree.Node node) {
        record Target(String titleKind, String genitive, String ddl) {}
        Target target = switch (node.kind()) {
            case TABLE -> new Target("таблица", "таблицы", node.table().sourceSql());
            case VIEW -> new Target("представление", "представления", node.view().sourceSql());
            case INDEX -> new Target("индекс", "индекса", node.index().sourceSql());
            case TRIGGER -> new Target("триггер", "триггера", node.trigger().sourceSql());
            default -> null;
        };
        if (target == null) {
            return;
        }
        String name = node.label();
        if (target.ddl() == null || target.ddl().isBlank()) {
            Dialogs.info(stage, "DDL",
                "Для " + target.genitive() + " «" + name + "» исходное определение недоступно.");
            return;
        }
        var service = connection.get().schema();
        DdlDialog.show(stage, tasks, status::setText, target.titleKind(), name, target.ddl(),
            path -> service.saveDdl(path, target.ddl()));
    }

    private void createView(SchemaTree.Node node) {
        var service = connection.get().schema();
        ViewDialog.create(stage).ifPresent(view ->
            SchemaChangeFlow.run(stage, tasks, service, "Создание представления",
                () -> service.prepareCreateView(node.schemaName(), view), applied(service)));
    }

    private void alterView(SchemaTree.Node node) {
        var service = connection.get().schema();
        var current = node.view();
        ViewDialog.edit(stage, current).ifPresent(replaced ->
            SchemaChangeFlow.run(stage, tasks, service, "Замена представления",
                () -> service.prepareReplaceView(node.schemaName(), replaced), applied(service)));
    }

    private void dropView(SchemaTree.Node node) {
        var service = connection.get().schema();
        var view = node.view();
        if (!DropConfirmDialog.confirm(stage, "Удалить представление «" + view.name() + "»?")) {
            return;
        }
        SchemaChangeFlow.run(stage, tasks, service, "Удаление представления",
            () -> service.prepareDropView(node.schemaName(), view.name()), applied(service));
    }

    /** Обновить дерево и статус, если подключение за время задачи не поменяли. */
    private Consumer<Database> applied(SchemaService service) {
        return database -> {
            if (connection.get() != null && connection.get().schema() == service) {
                showSchema(database);
                status.setText("Схема изменена");
            }
        };
    }

    private static String dependencyNotes(Dependencies dependencies) {
        StringBuilder text = new StringBuilder();
        appendReferences(text, "Зависит от: ", dependencies.requires());
        appendReferences(text, "Используется в: ", dependencies.usedBy());
        return text.toString();
    }

    private static void appendReferences(StringBuilder text, String caption, List<SchemaObjectRef> references) {
        if (!references.isEmpty()) {
            if (!text.isEmpty()) {
                text.append('\n');
            }
            text.append(caption).append(references.stream()
                .map(reference -> reference.kind() + " " + reference.schema() + "." + reference.name())
                .collect(Collectors.joining(", ")));
        }
    }

    private record VocabularyDraft(List<DataType> types, List<ConstraintKind> kinds) {}

    /** Столбцы таблиц указанной схемы для выбора в FOREIGN KEY. */
    private Map<String, List<String>> tableColumns(String schemaName) {
        var database = displayedSchema;
        if (database == null) {
            return Map.of();
        }
        for (var schema : database.schemas()) {
            if (!schema.name().equals(schemaName)) {
                continue;
            }
            var tables = new LinkedHashMap<String, List<String>>();
            for (var table : schema.tables()) {
                tables.put(table.name(), table.columns().stream().map(Column::name).toList());
            }
            return tables;
        }
        return Map.of();
    }

    private void showError(Throwable failure) {
        if (failure instanceof OperationCancelledException e) {
            status.setText(e.getMessage());
            return;
        }

        String message = ErrorText.mainMessage(failure);
        status.setText(message);
        Dialogs.error(stage, message, ErrorText.text(failure));
    }

    private static MenuItem item(String label, Runnable action) {
        MenuItem item = new MenuItem(label);
        item.setOnAction(event -> action.run());
        return item;
    }

    @Override
    public void close() {
        tasks.close();
        query.close();
    }
}
