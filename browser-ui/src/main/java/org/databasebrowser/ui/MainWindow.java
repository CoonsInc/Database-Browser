package org.databasebrowser.ui;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.SplitPane;
import javafx.scene.control.ToolBar;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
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
import org.databasebrowser.core.domain.connections.ConnectionParam;
import org.databasebrowser.core.domain.constraints.ConstraintKind;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.schema.ObjectKind;
import org.databasebrowser.core.domain.schema.SchemaObjectRef;
import org.databasebrowser.ui.common.BackgroundTasks;
import org.databasebrowser.ui.common.Dialogs;
import org.databasebrowser.ui.connection.ConnectionDialog;
import org.databasebrowser.ui.connection.ConnectionForm;
import org.databasebrowser.ui.connection.OpenedConnection;
import org.databasebrowser.ui.query.QueryPane;
import org.databasebrowser.ui.schema.AddColumnDialog;
import org.databasebrowser.ui.schema.AlterColumnDialog;
import org.databasebrowser.ui.schema.ConstraintEditor;
import org.databasebrowser.ui.schema.CreateIndexDialog;
import org.databasebrowser.ui.schema.CreateTableDialog;
import org.databasebrowser.ui.schema.DropConfirmDialog;
import org.databasebrowser.ui.schema.RenameColumnDialog;
import org.databasebrowser.ui.schema.SchemaChangeFlow;
import org.databasebrowser.ui.schema.SchemaTree;
import org.databasebrowser.ui.schema.ViewDialog;

public final class MainWindow implements AutoCloseable {
    private final Stage stage;
    private final ConnectionService connections;
    private final CsvService csv;
    private final Label status = new Label("База не подключена");
    private final ProgressIndicator progress = new ProgressIndicator();
    private final SchemaTree schema = new SchemaTree();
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
        schema.setContextMenu(new ContextMenu(
            createTableItem(),
            nodeAction("Добавить столбец…", SchemaTree.Kind.TABLE, this::addColumn),
            nodeAction("Удалить таблицу…", SchemaTree.Kind.TABLE, this::dropTable),
            nodeAction("Создать индекс…", SchemaTree.Kind.TABLE, this::createIndex),
            nodeAction("Добавить ограничение…", SchemaTree.Kind.TABLE, this::addConstraint),
            nodeAction("Удалить индекс…", SchemaTree.Kind.INDEX, this::dropIndex),
            nodeAction("Удалить ограничение…", SchemaTree.Kind.CONSTRAINT, this::dropConstraint),
            nodeAction("Создать представление…", SchemaTree.Kind.VIEWS, this::createView),
            nodeAction("Изменить представление…", SchemaTree.Kind.VIEW, this::alterView),
            nodeAction("Удалить представление…", SchemaTree.Kind.VIEW, this::dropView),
            nodeAction("Изменить столбец…", SchemaTree.Kind.COLUMN, this::alterColumn),
            nodeAction("Переименовать столбец…", SchemaTree.Kind.COLUMN, this::renameColumn),
            nodeAction("Удалить столбец…", SchemaTree.Kind.COLUMN, this::dropColumn)));

        SplitPane split = new SplitPane(schema, query);
        split.setDividerPositions(0.28);
        BorderPane.setMargin(split, new Insets(10));

        progress.getStyleClass().add("status-progress");
        progress.visibleProperty().bind(tasks.busy());
        progress.managedProperty().bind(progress.visibleProperty());
        HBox statusBar = new HBox(8, progress, status);
        statusBar.getStyleClass().add("status-bar");
        BorderPane.setMargin(statusBar, new Insets(0, 10, 8, 10));

        BorderPane root = new BorderPane(split, new VBox(menus(), toolbar()), null, statusBar, null);
        stage.setTitle("Database Browser");
        Scene scene = new Scene(root, 1000, 650);
        scene.getStylesheets().add(MainWindow.class.getResource("/styles.css").toExternalForm());
        stage.setScene(scene);
        stage.setMinWidth(690);
        stage.setMinHeight(440);
        stage.show();
    }

    private ToolBar toolbar() {
        Button open = new Button("Открыть");
        open.setOnAction(event -> open());
        open.disableProperty().bind(tasks.busy().or(connection.isNotNull()));
        return new ToolBar(open);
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
            new SeparatorMenuItem(), item("Выход", Platform::exit));

        MenuItem refresh = item("Обновить", this::refresh);
        refresh.disableProperty().bind(unavailable);
        MenuItem create = item("Создать таблицу…", this::newTable);
        create.disableProperty().bind(tasks.busy().or(createTableAvailable.not()));
        Menu schemaMenu = new Menu("Схема", null, refresh, create, new SeparatorMenuItem(),
            nodeAction("Добавить столбец…", SchemaTree.Kind.TABLE, this::addColumn),
            nodeAction("Удалить таблицу…", SchemaTree.Kind.TABLE, this::dropTable),
            nodeAction("Создать индекс…", SchemaTree.Kind.TABLE, this::createIndex),
            nodeAction("Добавить ограничение…", SchemaTree.Kind.TABLE, this::addConstraint),
            nodeAction("Удалить индекс…", SchemaTree.Kind.INDEX, this::dropIndex),
            nodeAction("Удалить ограничение…", SchemaTree.Kind.CONSTRAINT, this::dropConstraint),
            new SeparatorMenuItem(),
            nodeAction("Создать представление…", SchemaTree.Kind.VIEWS, this::createView),
            nodeAction("Изменить представление…", SchemaTree.Kind.VIEW, this::alterView),
            nodeAction("Удалить представление…", SchemaTree.Kind.VIEW, this::dropView),
            new SeparatorMenuItem(),
            nodeAction("Изменить столбец…", SchemaTree.Kind.COLUMN, this::alterColumn),
            nodeAction("Переименовать столбец…", SchemaTree.Kind.COLUMN, this::renameColumn),
            nodeAction("Удалить столбец…", SchemaTree.Kind.COLUMN, this::dropColumn));
        return new MenuBar(file, schemaMenu);
    }

    private MenuItem createTableItem() {
        MenuItem menuItem = new MenuItem("Создать таблицу…");
        menuItem.disableProperty().bind(tasks.busy().or(createTableAvailable.not())
            .or(selectedKindIsNot(SchemaTree.Kind.SCHEMA)));
        menuItem.setOnAction(event -> newTable());
        return menuItem;
    }

    private MenuItem nodeAction(String label, SchemaTree.Kind kind, Consumer<SchemaTree.Node> action) {
        MenuItem menuItem = new MenuItem(label);
        menuItem.disableProperty().bind(tasks.busy().or(createTableAvailable.not()).or(selectedKindIsNot(kind)));
        menuItem.setOnAction(event -> {
            SchemaTree.Node node = schema.selectedNode();
            if (node != null && node.kind() == kind) {
                action.accept(node);
            }
        });
        return menuItem;
    }

    private BooleanBinding selectedKindIsNot(SchemaTree.Kind kind) {
        return Bindings.createBooleanBinding(() -> {
            SchemaTree.Node node = schema.selectedNode();
            return node == null || node.kind() != kind;
        }, schema.selection());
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
        query.useConnection(current.sql());
        showSchema(opened.snapshot());
        status.setText(current.adapterName());
        stage.setTitle("Database Browser — " + current.displayName());
    }

    private void disconnect() {
        DatabaseServices current = connection.get();
        tasks.submit(() -> {
            current.close();
            return null;
        }, ignored -> {
            connection.set(null);
            createTableAvailable.set(false);
            query.useConnection(null);
            displayedSchema = null;
            schema.clear();
            status.setText("База не подключена");
            stage.setTitle("Database Browser");
        });
    }

    private void refresh() {
        tasks.submit(connection.get().schema()::refreshSchema, this::showSchema);
    }

    private void showSchema(Database snapshot) {
        displayedSchema = snapshot;
        schema.show(connection.get().displayName(), snapshot);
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

    private void newTable() {
        var connection = this.connection.get();
        var service = connection.schema();
        var vocabulary = connection.vocabulary();
        tasks.submit(() -> new VocabularyDraft(vocabulary.availableTypes(), vocabulary.availableConstraintKinds()),
            data -> CreateTableDialog.show(stage, data.types(), data.kinds()).ifPresent(table ->
                SchemaChangeFlow.run(stage, tasks, service, "Создание таблицы",
                    () -> service.prepareCreateTable(table), applied(service))));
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
        tasks.submit(vocabulary::availableTypes, types -> AlterColumnDialog.show(stage, types, current, table.name())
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
            ConstraintEditor.show(stage, kinds, columnNames).ifPresent(constraint ->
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

    private void showError(Throwable failure) {
        if (failure instanceof OperationCancelledException e) {
            status.setText(e.getMessage());
            return;
        }

        String message = failure instanceof CoreException e
            ? e.getMessage() : "Не удалось выполнить операцию";
        status.setText(message);
        Dialogs.error(stage, message);
    }

    private static MenuItem item(String label, Runnable action) {
        MenuItem item = new MenuItem(label);
        item.setOnAction(event -> action.run());
        return item;
    }

    @Override
    public void close() {
        tasks.close();
    }
}
