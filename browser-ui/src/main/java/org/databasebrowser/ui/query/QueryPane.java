package org.databasebrowser.ui.query;

import java.io.File;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import javafx.application.Platform;
import org.databasebrowser.core.application.services.TransactionService;
import org.databasebrowser.core.domain.sql.TransactionState;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.beans.property.ReadOnlyObjectWrapper;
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
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import org.databasebrowser.core.application.services.CsvService;
import org.databasebrowser.core.application.services.QueryResult;
import org.databasebrowser.core.application.services.SqlService;
import org.databasebrowser.core.domain.error.OperationCancelledException;
import org.databasebrowser.core.domain.export.CsvOptions;
import org.databasebrowser.core.domain.plan.PlanNode;
import org.databasebrowser.core.domain.sql.Row;
import org.databasebrowser.core.domain.sql.SqlBatch;
import org.databasebrowser.ui.common.BackgroundTasks;
import org.databasebrowser.ui.common.Dialogs;
import org.databasebrowser.ui.common.ErrorText;

public final class QueryPane extends BorderPane {
    private static final int BATCH_SIZE = 100;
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
    private final Label totalLabel = new Label();
    private final TransactionBar transactions = new TransactionBar();
    private final Label errorPanel = new Label();
    private final ReadOnlyBooleanWrapper connected = new ReadOnlyBooleanWrapper();
    private final ReadOnlyBooleanWrapper canBack = new ReadOnlyBooleanWrapper();
    private final ReadOnlyBooleanWrapper canForward = new ReadOnlyBooleanWrapper();
    private final ReadOnlyBooleanWrapper exportAvailable = new ReadOnlyBooleanWrapper();
    private final BackgroundTasks tasks;
    private final Consumer<String> status;
    private final Runnable refreshSchema;
    private final ExecutorService countExecutor = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "query-count");
        thread.setDaemon(true);
        return thread;
    });

    private TransactionService tx;
    private TransactionState state = TransactionState.AUTO_COMMIT;
    private SqlService sql;
    private QueryResult result;
    private int index = -1;
    private long knownTotal = -1;
    private Future<?> countTask;
    private long queryGeneration;

    public QueryPane(BackgroundTasks tasks, Consumer<String> status, Runnable refreshSchema) {
        this.tasks = tasks;
        this.status = status;
        this.refreshSchema = refreshSchema;
        planPane = new PlanPane(status);
        rememberedPane = new PlanPane(status);

        editor.setPromptText("Введите SQL");
        editor.setPrefRowCount(6);
        editor.getStyleClass().add("sql-text");
        table.getStyleClass().add("query-results");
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

        Button back = new Button("◀ Предыдущие " + BATCH_SIZE);
        back.disableProperty().bind(tasks.busy().or(canBack.not()));
        back.setOnAction(event -> back());

        Button next = new Button("Следующие " + BATCH_SIZE + " ▶");
        next.disableProperty().bind(tasks.busy().or(canForward.not()));
        next.setOnAction(event -> next());

        Button cancel = new Button("Остановить запрос");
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

        totalLabel.setPadding(new Insets(0, 12, 0, 0));
        totalLabel.setVisible(false);
        totalLabel.setManaged(false);
        Region buttonsSpacer = new Region();
        HBox.setHgrow(buttonsSpacer, Priority.ALWAYS);
        HBox buttons = new HBox(8, execute, explain, back, next, cancel, position, buttonsSpacer, totalLabel);
        buttons.setPadding(new Insets(0, 0, 0, 12));
        transactions.bindBusy(tasks.busy());
        VBox top = new VBox(8, editor, buttons, transactions, errorPanel);
        top.setPadding(new Insets(0, 0, 8, 0));
        setTop(top);
        setCenter(tabs);
    }

    public void useConnection(SqlService sql, TransactionService tx) {
        this.sql = sql;
        this.tx = tx;
        transactions.reset();
        transactions.setAvailable(tx != null);
        transactions.setConnected(sql != null);
        syncTransaction();
        clear();
    }

    public TransactionState transactionState() {
        return state;
    }

    public void syncTransaction() {
        state = tx == null ? TransactionState.AUTO_COMMIT : tx.state();
        transactions.showState(state);
        connected.set(sql != null && state != TransactionState.UNKNOWN);
        if (state == TransactionState.UNKNOWN) {
            clear();
        } else if (state == TransactionState.MANUAL_ACTIVE) {
            cancelCount();
            hideTotal();
        }
    }

    public void transactionCompleted() {
        clear();
        syncTransaction();
        refreshSchema.run();
    }

    public TransactionBar transactionBar() {
        return transactions;
    }

    public ReadOnlyBooleanProperty exportAvailable() {
        return exportAvailable.getReadOnlyProperty();
    }

    public void exportCsv(Window owner, CsvService csv) {
        var current = result;
        if (current == null) {
            return;
        }
        // Если уже известно, что результат не длиннее лимита, подтверждение не нужно.
        if (knownTotal < 0 || knownTotal > CsvExportDialog.DEFAULT_LIMIT) {
            if (!CsvExportDialog.confirm(owner)) {
                return;
            }
        }
        Dialogs.saveFile(owner, "Сохранить CSV", "result.csv", "csv").ifPresent(file -> {
            errorPanel.setText("");
            status.accept("Экспорт CSV…");
            var restricted = new LimitedCursor(current.exportCursor(), CsvExportDialog.DEFAULT_LIMIT);
            tasks.submitCancellable(cancelled ->
                csv.export(file.toPath(), restricted, CsvOptions.defaults(), cancelled),
                rows -> {
                    var exact = current.totalRows();
                    if (state != TransactionState.MANUAL_ACTIVE && exact.isPresent() && current == result) {
                        updateTotal(exact.getAsLong());
                        cancelCount();
                    }
                    status.accept(savedMessage(file, rows, restricted.limitApplied()));
                },
                this::showError);
        });
    }

    private static String savedMessage(File file, long rows, boolean limitApplied) {
        String message = "Сохранено " + rows + " строк в " + file.getPath();
        if (limitApplied) {
            message += " (лимит: первые " + CsvExportDialog.DEFAULT_LIMIT_TEXT + ")";
        }
        return message;
    }

    private void execute() {
        String statement = editor.getText();
        if (statement.isBlank()) {
            status.accept("Введите SQL");
            return;
        }

        clear();
        final long generation = queryGeneration;
        SqlService service = sql;
        status.accept("Выполняется запрос…");
        tabs.getSelectionModel().select(resultsTab);
        tasks.submitInterruptible(() -> service.executePaged(statement, QUERY_TIMEOUT, BATCH_SIZE),
            result -> show(result, statement, generation), this::showError);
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
        var before = state;
        syncTransaction();
        if (before == TransactionState.MANUAL_ACTIVE && state == TransactionState.MANUAL_IDLE) {
            clear();
            refreshSchema.run();
        }
        errorPanel.setText(ErrorText.text(failure));
        status.accept(failure instanceof OperationCancelledException
            ? "Операция отменена" : "Ошибка выполнения");
    }

    private void show(QueryResult result, String statement, long generation) {
        syncTransaction();
        if (generation != queryGeneration) {
            result.close();
            return;
        }
        var columns = result.columns();
        table.getColumns().clear();
        for (int i = 0; i < columns.size(); i++) {
            int position = i;
            TableColumn<Row, Object> column = new TableColumn<>(columns.get(i));
            column.setCellValueFactory(cell ->
                new ReadOnlyObjectWrapper<>(cell.getValue().valueAt(position)));
            column.setComparator((a, b) -> TableColumn.DEFAULT_COMPARATOR.compare(format(a), format(b)));
            column.setCellFactory(list -> new TableCell<>() {
                @Override
                protected void updateItem(Object item, boolean empty) {
                    super.updateItem(item, empty);
                    getStyleClass().removeAll("null-value", "number-value");
                    if (empty) {
                        setText(null);
                        return;
                    }
                    if (item == null) {
                        getStyleClass().add("null-value");
                    } else if (item instanceof Number) {
                        getStyleClass().add("number-value");
                    }
                    setText(format(item));
                }
            });
            table.getColumns().add(column);
        }
        if (columns.isEmpty()) {
            hideTotal();
            var affected = result.rowsAffected();
            status.accept(affected.isPresent() ? "Изменено строк · " + affected.getAsLong() : "Команда выполнена");
            refreshSchema.run();
        } else {
            this.result = result;
            if (state != TransactionState.MANUAL_ACTIVE) startCount(statement, result, generation);
            loadPage(0);
        }
    }

    /** Запускает подсчёт в отдельном потоке: он не блокирует листание и не занимает BackgroundTasks. */
    private void startCount(String statement, QueryResult target, long generation) {
        showTotalPending();
        cancelCount();
        SqlService service = sql;
        if (service == null || statement == null || statement.isBlank()) {
            return;
        }
        countTask = countExecutor.submit(() -> {
            try {
                long total = service.countRows(statement, QUERY_TIMEOUT);
                Platform.runLater(() -> applyTotalCount(generation, target, total));
            } catch (RuntimeException ignored) {
                // Подсчёт вспомогательный: при ошибке или отмене листание результата продолжается.
            }
        });
    }

    private void applyTotalCount(long generation, QueryResult target, long total) {
        if (state == TransactionState.MANUAL_ACTIVE || generation != queryGeneration || result != target) {
            return;
        }
        updateTotal(target.totalRows().orElse(total));
    }

    private void showTotalPending() {
        totalLabel.setText("Всего строк: ...");
        totalLabel.setVisible(true);
        totalLabel.setManaged(true);
    }

    private void updateTotal(long total) {
        knownTotal = total;
        totalLabel.setText("Всего строк: " + total);
        totalLabel.setVisible(true);
        totalLabel.setManaged(true);
    }

    private void hideTotal() {
        knownTotal = -1;
        totalLabel.setText("");
        totalLabel.setVisible(false);
        totalLabel.setManaged(false);
    }

    private void cancelCount() {
        if (countTask != null) {
            countTask.cancel(true);
            countTask = null;
        }
    }

    private void back() {
        loadPage(index - 1);
    }

    private void next() {
        loadPage(index + 1);
    }

    private void loadPage(int target) {
        var current = result;
        errorPanel.setText("");
        status.accept("Чтение порции…");
        tasks.submitInterruptible(() -> current.page(target), page -> showAt(target, page), this::showError);
    }

    private void showAt(int target, SqlBatch shown) {
        index = target;
        table.getItems().setAll(shown.rows());
        exportAvailable.set(true);
        canBack.set(index > 0);
        canForward.set(!shown.complete());

        List<Row> rows = shown.rows();
        long rowsBefore = (long) index * BATCH_SIZE;
        long from = rowsBefore + 1;
        if (shown.complete() && state != TransactionState.MANUAL_ACTIVE) {
            var current = result;
            long exact = current == null ? rowsBefore + rows.size()
                : current.totalRows().orElse(rowsBefore + rows.size());
            updateTotal(exact);
            cancelCount();
        }
        String label = rows.isEmpty() ? "Строк нет" : "Строки " + from + "–" + (from + rows.size() - 1);
        if (shown.complete()) {
            label += " (конец)";
        }
        position.setText(label);
        status.accept(label);
    }

    public void closeResult() {
        cancelCount();
        queryGeneration++;
        if (result != null) {
            result.close();
            result = null;
        }
    }

    public void close() {
        closeResult();
        countExecutor.shutdownNow();
    }

    private void clear() {
        closeResult();
        hideTotal();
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
