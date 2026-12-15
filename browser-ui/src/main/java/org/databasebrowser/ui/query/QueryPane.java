package org.databasebrowser.ui.query;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Consumer;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import org.databasebrowser.core.application.services.CsvService;
import org.databasebrowser.core.application.services.SqlService;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.export.CsvOptions;
import org.databasebrowser.core.domain.plan.PlanNode;
import org.databasebrowser.core.domain.sql.Row;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.core.domain.sql.SqlCursor;
import org.databasebrowser.ui.common.BackgroundTasks;
import org.databasebrowser.ui.common.Dialogs;

public final class QueryPane extends BorderPane {
    private static final int BATCH_SIZE = 100;
    private static final int MAX_BATCHES = 200;
    private static final Duration QUERY_TIMEOUT = Duration.ofSeconds(30);

    private final TextArea editor = new TextArea();
    private final TableView<Row> table = new TableView<>();
    private final TabPane tabs = new TabPane();
    private final Tab resultsTab = new Tab("Результат");
    private final Tab planTab = new Tab("План");
    private final PlanPane planPane;
    private final PlanPane rememberedPane;
    private final SplitPane planSplit = new SplitPane();
    private final StackPane planArea = new StackPane();
    private final Button rememberPlan = new Button("Запомнить план");
    private final Button forgetPlan = new Button("Забыть план");
    private List<PlanNode> lastPlan = List.of();
    private List<PlanNode> remembered = List.of();
    private final Label position = new Label();
    private final Label errorPanel = new Label();
    private final ReadOnlyBooleanWrapper connected = new ReadOnlyBooleanWrapper();
    private final ReadOnlyBooleanWrapper canBack = new ReadOnlyBooleanWrapper();
    private final ReadOnlyBooleanWrapper canForward = new ReadOnlyBooleanWrapper();
    private final ReadOnlyBooleanWrapper exportAvailable = new ReadOnlyBooleanWrapper();
    private final BackgroundTasks tasks;
    private final Consumer<String> status;
    private final Runnable refreshSchema;

    private SqlService sql;
    private SqlCursor cursor;
    private List<String> columns = List.of();
    private final List<SqlBatch> batches = new ArrayList<>();
    private int index = -1;
    private int batchesLoaded;

    public QueryPane(BackgroundTasks tasks, Consumer<String> status, Runnable refreshSchema) {
        this.tasks = tasks;
        this.status = status;
        this.refreshSchema = refreshSchema;
        planPane = new PlanPane(status);
        rememberedPane = new PlanPane(status);

        editor.setPromptText("Введите SQL");
        editor.setPrefRowCount(6);
        editor.getStyleClass().add("sql-text");
        table.setPlaceholder(new Label("Выполните запрос"));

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

        errorPanel.setWrapText(true);
        errorPanel.getStyleClass().add("error-panel");
        errorPanel.visibleProperty().bind(errorPanel.textProperty().isNotEmpty());
        errorPanel.managedProperty().bind(errorPanel.visibleProperty());

        Button back = new Button("Назад");
        back.disableProperty().bind(tasks.busy().or(canBack.not()));
        back.setOnAction(event -> back());

        Button next = new Button("Следующие " + BATCH_SIZE);
        next.disableProperty().bind(tasks.busy().or(canForward.not()));
        next.setOnAction(event -> next());

        Button cancel = new Button("Отменить");
        cancel.disableProperty().bind(tasks.cancellable().not());
        cancel.setOnAction(event -> tasks.cancel());

        resultsTab.setClosable(false);
        planTab.setClosable(false);
        resultsTab.setContent(table);
        rememberPlan.setOnAction(event -> rememberPlan());
        forgetPlan.setOnAction(event -> forgetPlan());
        HBox planButtons = new HBox(8, rememberPlan, forgetPlan);
        planButtons.setPadding(new Insets(4, 0, 8, 12));
        BorderPane planContent = new BorderPane();
        planContent.setTop(planButtons);
        planContent.setCenter(planArea);
        planTab.setContent(planContent);
        tabs.getTabs().addAll(resultsTab, planTab);
        layoutPlanArea();
        updatePlanButtons();

        HBox buttons = new HBox(8, execute, explain, back, next, cancel, position);
        buttons.setPadding(new Insets(0, 0, 0, 12));
        VBox top = new VBox(8, editor, buttons, errorPanel);
        top.setPadding(new Insets(0, 0, 8, 0));
        setTop(top);
        setCenter(tabs);
    }

    public void useConnection(SqlService sql) {
        this.sql = sql;
        connected.set(sql != null);
        clear();
    }

    public ReadOnlyBooleanProperty exportAvailable() {
        return exportAvailable.getReadOnlyProperty();
    }

    public void exportCsv(Window owner, CsvService csv) {
        SqlService service = sql;
        List<String> exportedColumns = List.copyOf(columns);
        List<SqlBatch> cached = List.copyOf(batches);
        SqlCursor live = cursor;
        int evicted = batchesLoaded - batches.size();
        if (service == null || exportedColumns.isEmpty() || cached.isEmpty()) {
            status.accept("Выполните запрос");
            return;
        }

        // Экспорт не перезапускает запрос: пишет сохранённые порции и дочитывает остаток курсора.
        Dialogs.saveFile(owner, "Сохранить CSV", "result.csv", "csv").ifPresent(file ->
            tasks.submitInterruptible(() -> csv.export(file.toPath(),
                    new CachedResultCursor(exportedColumns, cached,
                        live == null ? null : size -> service.cursors().fetch(live, size),
                        service.cursors()::close),
                    CsvOptions.defaults()),
                rows -> {
                    dropExportedCursor();
                    status.accept("Строк в CSV · " + rows
                        + (evicted > 0 ? " · начало вытеснено из кеша, экспортированы последние "
                            + batches.size() + " порций" : ""));
                },
                failure -> {
                    dropExportedCursor();
                    showError(failure);
                }));
    }

    /** Экспорт закрыл экранный курсор: листать дальше нельзя — только перезапуск запроса. */
    private void dropExportedCursor() {
        if (cursor != null) {
            cursor = null;
            canForward.set(index < batches.size() - 1);
        }
    }

    private void execute() {
        String statement = editor.getText();
        if (statement.isBlank()) {
            status.accept("Введите SQL");
            return;
        }

        clear();
        SqlService service = sql;
        status.accept("Выполняется запрос…");
        tabs.getSelectionModel().select(resultsTab);
        tasks.submitInterruptible(() -> service.execute(statement, QUERY_TIMEOUT), this::show, this::showError);
    }

    private void explain() {
        String statement = editor.getText();
        if (statement.isBlank()) {
            status.accept("Введите SQL");
            return;
        }

        errorPanel.setText("");
        SqlService service = sql;
        status.accept("Строится план…");
        tasks.submitInterruptible(() -> service.explain(statement, QUERY_TIMEOUT, false), nodes -> {
            status.accept("План построен");
            lastPlan = nodes;
            planPane.show(nodes, remembered.isEmpty() ? null : remembered);
            tabs.getSelectionModel().select(planTab);
            updatePlanButtons();
        }, this::showError);
    }

    private void rememberPlan() {
        remembered = lastPlan;
        rememberedPane.show(remembered);
        planPane.show(lastPlan, remembered);
        layoutPlanArea();
        updatePlanButtons();
        status.accept("План запомнен — карточки с другим типом доступа подсвечены");
    }

    private void forgetPlan() {
        remembered = List.of();
        rememberedPane.show(List.of());
        planPane.show(lastPlan, null);
        layoutPlanArea();
        updatePlanButtons();
        status.accept("Сравнение сброшено");
    }

    private void layoutPlanArea() {
        if (remembered.isEmpty()) {
            planArea.getChildren().setAll(planPane);
        } else {
            planSplit.getItems().setAll(planPane, rememberedPane);
            planArea.getChildren().setAll(planSplit);
        }
    }

    private void updatePlanButtons() {
        rememberPlan.setDisable(lastPlan.isEmpty());
        forgetPlan.setDisable(remembered.isEmpty());
    }

    private void showError(Throwable failure) {
        errorPanel.setText(failure instanceof CoreException e
            ? e.getMessage() : "Не удалось выполнить операцию");
        status.accept(failure instanceof OperationCancelledException
            ? "Операция отменена" : "Ошибка выполнения");
    }

    private void show(SqlCursor result) {
        cursor = result;
        columns = result.columns();
        table.getColumns().clear();
        for (int i = 0; i < columns.size(); i++) {
            int position = i;
            TableColumn<Row, String> column = new TableColumn<>(columns.get(i));
            column.setCellValueFactory(cell ->
                new ReadOnlyStringWrapper(format(cell.getValue().valueAt(position))));
            column.setCellFactory(list -> new TableCell<>() {
                @Override
                protected void updateItem(String item, boolean empty) {
                    super.updateItem(item, empty);
                    getStyleClass().removeAll("null-value", "number-value");
                    if (empty || getTableRow() == null || getTableRow().getItem() == null) {
                        setText(null);
                        return;
                    }
                    Object value = getTableRow().getItem().valueAt(position);
                    if (value == null) {
                        getStyleClass().add("null-value");
                    } else if (value instanceof Number) {
                        getStyleClass().add("number-value");
                    }
                    setText(item);
                }
            });
            table.getColumns().add(column);
        }
        if (columns.isEmpty()) {
            cursor = null;
            var affected = result.rowsAffected();
            status.accept(affected.isPresent() ? "Изменено строк · " + affected.getAsLong() : "Команда выполнена");
            refreshSchema.run();
        } else {
            fetchMore();
        }
    }

    private void back() {
        showAt(index - 1);
    }

    private void next() {
        if (index + 1 < batches.size()) {
            showAt(index + 1);
        } else {
            fetchMore();
        }
    }

    private void fetchMore() {
        status.accept("Чтение следующей порции…");
        SqlCursor current = cursor;
        tasks.submitInterruptible(() -> sql.cursors().fetch(current, BATCH_SIZE), loaded -> {
            batches.add(loaded);
            batchesLoaded++;
            if (batches.size() > MAX_BATCHES) {
                batches.remove(0);
            }
            if (loaded.complete()) {
                cursor = null;
            }
            showAt(batches.size() - 1);
        }, this::showError);
    }

    private void showAt(int target) {
        index = target;
        SqlBatch shown = batches.get(target);
        table.getItems().setAll(shown.rows());
        exportAvailable.set(!columns.isEmpty());
        canBack.set(index > 0);
        canForward.set(cursor != null || index < batches.size() - 1);

        List<Row> rows = shown.rows();
        int ordinal = batchesLoaded - batches.size() + index;
        int from = ordinal * BATCH_SIZE + 1;
        String label = rows.isEmpty() ? "Строк нет" : "Строки " + from + "–" + (from + rows.size() - 1);
        if (shown.complete()) {
            label += " (конец)";
        }
        position.setText(label);
        status.accept(label);
    }

    private void clear() {
        cursor = null;
        columns = List.of();
        batches.clear();
        batchesLoaded = 0;
        index = -1;
        position.setText("");
        errorPanel.setText("");
        lastPlan = List.of();
        remembered = List.of();
        planPane.show(List.of());
        rememberedPane.show(List.of());
        layoutPlanArea();
        updatePlanButtons();
        table.getItems().clear();
        table.getColumns().clear();
        canBack.set(false);
        canForward.set(false);
        exportAvailable.set(false);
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
