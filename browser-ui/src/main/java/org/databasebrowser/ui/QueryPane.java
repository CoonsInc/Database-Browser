package org.databasebrowser.ui;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import org.databasebrowser.core.application.CsvService;
import org.databasebrowser.core.application.sql.SqlOptions;
import org.databasebrowser.core.application.sql.SqlResult;
import org.databasebrowser.core.application.sql.SqlService;
import org.databasebrowser.core.domain.sql.PlanNode;
import org.databasebrowser.core.domain.sql.Row;
import org.databasebrowser.core.domain.sql.SqlBatch;

final class QueryPane extends BorderPane {
    private static final int BATCH_SIZE = 100;

    private final TextArea editor = new TextArea();
    private final TableView<Row> table = new TableView<>();
    private final ReadOnlyBooleanWrapper connected = new ReadOnlyBooleanWrapper();
    private final ReadOnlyBooleanWrapper moreRows = new ReadOnlyBooleanWrapper();
    private final ReadOnlyBooleanWrapper exportAvailable = new ReadOnlyBooleanWrapper();
    private final BackgroundTasks tasks;
    private final Consumer<String> status;

    private SqlService sql;
    private UUID resultId;
    private List<String> columns = List.of();
    private SqlBatch batch = new SqlBatch(List.of(), true);

    QueryPane(BackgroundTasks tasks, Consumer<String> status) {
        this.tasks = tasks;
        this.status = status;

        editor.setPromptText("Введите SQL");
        editor.setPrefRowCount(6);
        table.setPlaceholder(new Label("Результаты запроса"));

        Button execute = new Button("Выполнить");
        execute.disableProperty().bind(tasks.busy().or(connected.not()));
        execute.setOnAction(event -> execute());
        editor.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.isShortcutDown() && event.getCode() == KeyCode.ENTER && !execute.isDisabled()) {
                execute.fire();
                event.consume();
            }
        });

        Button explain = new Button("План");
        explain.disableProperty().bind(tasks.busy().or(connected.not()));
        explain.setOnAction(event -> explain());

        Button next = new Button("Следующие " + BATCH_SIZE);
        next.disableProperty().bind(tasks.busy().or(moreRows.not()));
        next.setOnAction(event -> fetch());

        Button cancel = new Button("Отменить");
        cancel.disableProperty().bind(tasks.cancellable().not());
        cancel.setOnAction(event -> tasks.cancel());

        VBox top = new VBox(8, editor, new HBox(8, execute, explain, next, cancel));
        top.setPadding(new Insets(0, 0, 8, 0));
        setTop(top);
        setCenter(table);
    }

    void useSession(SqlService sql) {
        this.sql = sql;
        connected.set(sql != null);
        clear();
    }

    ReadOnlyBooleanProperty exportAvailable() {
        return exportAvailable.getReadOnlyProperty();
    }

    void exportCsv(Window owner, CsvService csv) {
        Dialogs.saveFile(owner, "Сохранить CSV", "result.csv", "csv").ifPresent(file -> {
            List<String> exportedColumns = columns;
            SqlBatch exportedBatch = batch;
            tasks.submitCancellable(cancelled -> csv.exportSelectedBatch(file.toPath(), exportedColumns, exportedBatch, cancelled),
                rows -> status.accept("Строк в CSV · " + rows));
        });
    }

    private void execute() {
        String statement = editor.getText();
        if (statement.isBlank()) {
            status.accept("Введите SQL");
            return;
        }

        UUID previous = resultId;
        clear();
        SqlService service = sql;
        UUID operation = service.newOperationId();
        status.accept("Выполняется запрос…");
        tasks.submitCancellable(cancelled -> {
            if (previous != null) {
                service.closeResult(previous);
            }
            return service.execute(operation, statement, SqlOptions.defaults(BATCH_SIZE), cancelled);
        }, this::show);
    }

    private void explain() {
        String statement = editor.getText();
        if (statement.isBlank()) {
            status.accept("Введите SQL");
            return;
        }

        SqlService service = sql;
        status.accept("Строится план…");
        UUID operation = service.newOperationId();
        tasks.submitCancellable(cancelled -> service.explain(operation, statement, Duration.ofSeconds(30), false,
            cancelled), nodes -> {
            var text = new StringBuilder();
            appendPlan(text, nodes, "");
            status.accept("План построен");
            Dialogs.preview(getScene().getWindow(), "План запроса", "", text.toString(), ButtonType.OK);
        });
    }

    private void fetch() {
        SqlService service = sql;
        moreRows.set(false);
        status.accept("Чтение следующей порции…");
        UUID result = resultId;
        tasks.submitCancellable(cancelled -> service.fetchRows(result, BATCH_SIZE, cancelled), this::showBatch);
    }

    private void show(SqlResult result) {
        resultId = result.resultId().orElse(null);
        columns = result.columns();
        table.getColumns().clear();
        for (int i = 0; i < columns.size(); i++) {
            int position = i;
            TableColumn<Row, String> column = new TableColumn<>(columns.get(i));
            column.setCellValueFactory(cell ->
                new ReadOnlyStringWrapper(format(cell.getValue().valueAt(position))));
            table.getColumns().add(column);
        }
        showBatch(result.firstBatch());
        if (columns.isEmpty()) {
            var affected = result.rowsAffected();
            status.accept(affected.isPresent() ? "Изменено строк · " + affected.getAsLong() : "Команда выполнена");
        }
    }

    private void showBatch(SqlBatch batch) {
        this.batch = batch;
        table.getItems().setAll(batch.rows());
        if (batch.complete()) {
            resultId = null;
        }
        moreRows.set(!batch.complete());
        exportAvailable.set(!columns.isEmpty());
        status.accept("Строк в порции · " + batch.rows().size());
    }

    private void clear() {
        resultId = null;
        columns = List.of();
        batch = new SqlBatch(List.of(), true);
        table.getItems().clear();
        table.getColumns().clear();
        moreRows.set(false);
        exportAvailable.set(false);
    }

    private static void appendPlan(StringBuilder text, List<PlanNode> nodes, String indent) {
        for (PlanNode node : nodes) {
            text.append(indent).append(node.raw()).append('\n');
            appendPlan(text, node.children(), indent + "  ");
        }
    }

    private static String format(Object value) {
        if (value == null) {
            return "NULL";
        }
        if (value instanceof byte[] bytes) {
            return "0x" + HexFormat.of().formatHex(bytes);
        }
        if (value instanceof BigDecimal number) {
            return number.toPlainString();
        }
        return value.toString();
    }
}
