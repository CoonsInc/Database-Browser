package org.databasebrowser.ui;

import java.util.stream.Collectors;
import java.util.stream.Stream;
import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.SplitPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;
import org.databasebrowser.core.application.DatabaseServices;
import org.databasebrowser.core.application.services.ConnectionService;
import org.databasebrowser.core.application.services.CsvService;
import org.databasebrowser.core.application.services.SchemaService;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.SchemaChangeDraft;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.ui.common.BackgroundTasks;
import org.databasebrowser.ui.common.Dialogs;
import org.databasebrowser.ui.connection.ConnectionDialog;
import org.databasebrowser.ui.connection.ConnectionForm;
import org.databasebrowser.ui.connection.OpenedConnection;
import org.databasebrowser.ui.query.QueryPane;
import org.databasebrowser.ui.schema.CreateTableDialog;
import org.databasebrowser.ui.schema.SchemaTree;

public final class MainWindow implements AutoCloseable {
    private final Stage stage;
    private final ConnectionService connections;
    private final CsvService csv;
    private final Label status = new Label("База не подключена");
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
        SplitPane split = new SplitPane(schema, query);
        split.setDividerPositions(0.28);
        BorderPane.setMargin(split, new Insets(10));
        BorderPane.setMargin(status, new Insets(0, 10, 8, 10));

        BorderPane root = new BorderPane(split, menus(), null, status, null);
        stage.setTitle("Database Browser");
        stage.setScene(new Scene(root, 1000, 650));
        stage.setMinWidth(690);
        stage.setMinHeight(440);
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
        MenuItem csvFile = item("CSV текущей порции…", () -> query.exportCsv(stage, csv));
        csvFile.disableProperty().bind(tasks.busy().or(query.exportAvailable().not()));
        Menu file = new Menu("Файл", null, open, disconnect, new SeparatorMenuItem(), ddl, csvFile,
            new SeparatorMenuItem(), item("Выход", Platform::exit));

        MenuItem refresh = item("Обновить", this::refresh);
        refresh.disableProperty().bind(unavailable);
        MenuItem create = item("Создать таблицу…", this::newTable);
        create.disableProperty().bind(tasks.busy().or(createTableAvailable.not()));
        return new MenuBar(file, new Menu("Схема", null, refresh, create));
    }

    private void open() {
        ConnectionDialog.show(stage, connections).ifPresent(form -> {
            status.setText("Подключение…");
            tasks.submit(() -> open(form), this::showConnection);
        });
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
        var current = connection.get();
        var service = current.schema();
        var vocabulary = current.vocabulary();
        CreateTableDialog.show(stage, vocabulary.availableTypes(), vocabulary.availableConstraintKinds()).ifPresent(table ->
            tasks.submit(() -> service.prepareCreateTable(table), draft -> confirm(service, draft)));
    }

    private void confirm(SchemaService service, SchemaChangeDraft draft) {
        String messages = Stream.concat(draft.warnings().stream(), draft.errors().stream())
            .collect(Collectors.joining("\n"));
        var apply = new ButtonType("Применить", ButtonBar.ButtonData.OK_DONE);
        boolean accepted = Dialogs.preview(stage, "Изменение схемы", messages, draft.ddl(),
            draft.blocked() ? ButtonType.OK : apply);

        if (accepted && !draft.blocked()) {
            tasks.submit(() -> {
                service.applyChange(draft);
                return service.readSchema();
            }, database -> {
                if (connection.get() != null && connection.get().schema() == service) {
                    showSchema(database);
                    status.setText("Схема изменена");
                }
            });
        }
    }

    private void showError(Throwable failure) {
        status.setText(failure instanceof CoreException e
            ? e.getMessage() : "Не удалось выполнить операцию");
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
