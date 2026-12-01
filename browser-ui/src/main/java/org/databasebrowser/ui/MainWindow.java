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
import org.databasebrowser.core.application.CsvService;
import org.databasebrowser.core.application.session.BrowserSessions;
import org.databasebrowser.core.application.session.SessionUseCases;
import org.databasebrowser.core.application.schema.DdlPreview;
import org.databasebrowser.core.application.schema.Preparation;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.DdlOperation;
import org.databasebrowser.core.domain.error.CoreException;

public final class MainWindow implements AutoCloseable {
    private final Stage stage;
    private final BrowserSessions sessions;
    private final CsvService csv;
    private final Label status = new Label("База не подключена");
    private final SchemaTree schema = new SchemaTree();
    private final BackgroundTasks tasks = new BackgroundTasks(this::showError);
    private final QueryPane query = new QueryPane(tasks, status::setText);
    private final SimpleObjectProperty<SessionUseCases> connection = new SimpleObjectProperty<>();
    private final SimpleBooleanProperty createTableAvailable = new SimpleBooleanProperty();

    public MainWindow(Stage stage, BrowserSessions sessions, CsvService csv) {
        this.stage = stage;
        this.sessions = sessions;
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
        open.disableProperty().bind(tasks.busy());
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
        ConnectionDialog.show(stage, sessions).ifPresent(form -> {
            SessionUseCases previous = connection.get();
            status.setText("Подключение…");
            tasks.submit(() -> open(form, previous), this::showConnection);
        });
    }

    private OpenedConnection open(ConnectionForm form, SessionUseCases previous) {
        SessionUseCases opened = sessions.open(form.adapter(), form.name(), form.values());
        try {
            var result = new OpenedConnection(opened, opened.schema().readSchema(), opened.schema().canCreateTable(),
                opened.description());
            if (previous != null) {
                previous.close();
            }
            return result;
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
        SessionUseCases current = opened.connection();
        connection.set(current);
        createTableAvailable.set(opened.canCreateTable());
        query.useSession(current.sql());
        showSchema(opened.snapshot());
        status.setText(opened.description());
    }

    private void disconnect() {
        SessionUseCases current = connection.get();
        tasks.submit(() -> {
            current.close();
            return null;
        }, ignored -> {
            connection.set(null);
            createTableAvailable.set(false);
            query.useSession(null);
            schema.clear();
            status.setText("База не подключена");
        });
    }

    private void refresh() {
        tasks.submit(connection.get().schema()::readSchema, this::showSchema);
    }

    private void showSchema(Database snapshot) {
        schema.show(connection.get().displayName(), snapshot);
    }

    private void exportDdl() {
        var service = connection.get().schema();
        tasks.submit(service::previewDdl, this::saveDdl);
    }

    private void saveDdl(DdlPreview ddl) {
        var save = new ButtonType("Сохранить", ButtonBar.ButtonData.OK_DONE);
        if (!Dialogs.preview(stage, "DDL схемы", String.join("\n", ddl.warnings()), ddl.sql(), save)) {
            return;
        }

        var service = connection.get().schema();
        Dialogs.saveFile(stage, "Сохранить DDL", "schema.sql", "sql").ifPresent(file ->
            tasks.submit(() -> {
                service.saveDdlPreview(file.toPath(), ddl);
                return null;
            }, ignored -> status.setText("DDL сохранён")));
    }

    private void newTable() {
        var service = connection.get().schema();
        CreateTableDialog.show(stage, service.availableTypes(), service.primaryKeyKind()).ifPresent(table ->
            tasks.submit(() -> service.prepareCreateTable(table), this::confirm));
    }

    private void confirm(Preparation preparation) {
        if (!preparation.problems().isEmpty()) {
            String errors = preparation.problems().stream().map(problem -> problem.path() + " · " + problem.message())
                .collect(Collectors.joining("\n"));
            Dialogs.preview(stage, "Проверьте поля", errors, "", ButtonType.OK);
            return;
        }

        var plan = preparation.preview();
        String sql = plan.operations().stream().map(DdlOperation::sql).collect(Collectors.joining(";\n\n"));
        String messages = plan.operations().stream()
            .flatMap(operation -> Stream.concat(operation.warnings().stream(), operation.errors().stream()))
            .collect(Collectors.joining("\n"));
        var apply = new ButtonType("Применить", ButtonBar.ButtonData.OK_DONE);
        var id = preparation.planId();
        boolean accepted = Dialogs.preview(stage, "Изменение схемы", messages, sql,
            id.isEmpty() ? ButtonType.OK : apply);
        if (id.isEmpty()) {
            return;
        }

        var service = connection.get().schema();
        if (accepted) {
            tasks.submit(() -> {
                service.applyChange(id.orElseThrow());
                return service.readSchema();
            }, database -> {
                showSchema(database);
                status.setText("Схема изменена");
            });
        } else {
            tasks.submit(() -> {
                service.discardPlan(id.orElseThrow());
                return null;
            }, ignored -> { });
        }
    }

    private void showError(Throwable failure) {
        status.setText(failure instanceof CoreException e
            ? e.code() + " · " + e.getMessage() : "Не удалось выполнить операцию");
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
