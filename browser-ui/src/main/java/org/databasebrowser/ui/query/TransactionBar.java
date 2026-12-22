package org.databasebrowser.ui.query;

import java.util.function.Consumer;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;

/**
 * Полоса явных транзакций: переключатель autocommit, признак открытой транзакции и кнопки
 * фиксации/отката для изменений данных.
 *
 * <p>Пока core не предоставляет API ручных транзакций, полоса скрыта и не участвует в раскладке.
 * Когда API появится, интеграция включает её через {@link #setAvailable(boolean)} и передаёт
 * обработчики через {@link #setHandlers(Runnable, Runnable, Consumer)}; состояние открытой
 * транзакции приходит из core через {@link #setInTransaction(boolean)}.
 */
public final class TransactionBar extends HBox {
    private final CheckBox autoCommit = new CheckBox("Автоподтверждение");
    private final Label state = new Label();
    private final Button commit = new Button("Зафиксировать");
    private final Button rollback = new Button("Откатить");
    private final BooleanProperty inTransaction = new SimpleBooleanProperty(false);
    private final BooleanProperty busy = new SimpleBooleanProperty(false);
    private final BooleanProperty connected = new SimpleBooleanProperty(false);
    private final BooleanProperty available = new SimpleBooleanProperty(false);
    private Runnable onCommit = () -> {};
    private Runnable onRollback = () -> {};
    private Consumer<Boolean> onAutoCommitChange = ignored -> {};
    private boolean suppressModeEvent;

    public TransactionBar() {
        super(8);
        getStyleClass().add("transaction-bar");
        setAlignment(Pos.CENTER_LEFT);

        autoCommit.setSelected(true);
        autoCommit.setTooltip(new Tooltip(
            "Снятая галочка включает ручную фиксацию: изменения данных копятся в транзакции "
                + "до нажатия «Зафиксировать» или «Откатить»"));
        state.getStyleClass().add("transaction-state");

        autoCommit.disableProperty().bind(inTransaction.or(busy).or(connected.not()));
        commit.disableProperty().bind(inTransaction.not().or(autoCommit.selectedProperty())
            .or(busy).or(connected.not()));
        rollback.disableProperty().bind(inTransaction.not().or(autoCommit.selectedProperty())
            .or(busy).or(connected.not()));

        commit.setOnAction(event -> onCommit.run());
        rollback.setOnAction(event -> onRollback.run());
        autoCommit.selectedProperty().addListener((observable, was, now) -> {
            if (!suppressModeEvent) {
                onAutoCommitChange.accept(now);
            }
            updateState();
        });
        inTransaction.addListener((observable, was, now) -> {
            if (now && autoCommit.isSelected()) {
                inTransaction.set(false);
                return;
            }
            updateState();
        });
        available.addListener((observable, was, now) -> updateState());
        setVisible(false);
        setManaged(false);
        updateState();
    }

    /** Показывает полосу, когда core умеет ручные транзакции; без этого она скрыта. */
    public void setAvailable(boolean value) {
        available.set(value);
    }

    public void bindBusy(ReadOnlyBooleanProperty property) {
        busy.bind(property);
    }

    public void setConnected(boolean value) {
        connected.set(value);
    }

    public void setInTransaction(boolean active) {
        inTransaction.set(active);
    }

    /** Передаёт обработчики, которые будут вызывать сервис core в фоне. */
    public void setHandlers(Runnable commit, Runnable rollback, Consumer<Boolean> autoCommitChange) {
        onCommit = commit == null ? () -> {} : commit;
        onRollback = rollback == null ? () -> {} : rollback;
        onAutoCommitChange = autoCommitChange == null ? ignored -> {} : autoCommitChange;
    }

    /** Синхронизирует переключатель с режимом core, не вызывая обработчик смены режима. */
    public void setAutoCommitMode(boolean enabled) {
        suppressModeEvent = true;
        try {
            autoCommit.setSelected(enabled);
        } finally {
            suppressModeEvent = false;
        }
        if (enabled) {
            inTransaction.set(false);
        }
        updateState();
    }

    /** Сбрасывает полосу при смене или закрытии подключения. */
    public void reset() {
        suppressModeEvent = true;
        try {
            autoCommit.setSelected(true);
        } finally {
            suppressModeEvent = false;
        }
        inTransaction.set(false);
        updateState();
    }

    private void updateState() {
        if (!available.get()) {
            setVisible(false);
            setManaged(false);
            return;
        }
        setVisible(true);
        setManaged(true);
        state.getStyleClass().remove("transaction-state-active");
        if (autoCommit.isSelected()) {
            state.setText("Режим: автоподтверждение");
        } else if (inTransaction.get()) {
            state.setText("Транзакция открыта — есть незафиксированные изменения");
            state.getStyleClass().add("transaction-state-active");
        } else {
            state.setText("Режим: ручная фиксация");
        }
    }
}
