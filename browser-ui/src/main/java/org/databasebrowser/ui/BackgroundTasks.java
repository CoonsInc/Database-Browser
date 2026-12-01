package org.databasebrowser.ui;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.concurrent.Task;

/** Последовательно выполняет обращения к ядру вне потока JavaFX. */
final class BackgroundTasks implements AutoCloseable {
    private final ExecutorService worker = Executors.newSingleThreadExecutor(action -> {
        Thread thread = new Thread(action, "database-browser");
        thread.setDaemon(true);
        return thread;
    });
    private final ReadOnlyBooleanWrapper busy = new ReadOnlyBooleanWrapper();
    private final ReadOnlyBooleanWrapper cancellable = new ReadOnlyBooleanWrapper();
    private final Consumer<Throwable> error;
    private Runnable cancellation;
    private boolean closed;

    BackgroundTasks(Consumer<Throwable> error) {
        this.error = error;
    }

    ReadOnlyBooleanProperty busy() {
        return busy.getReadOnlyProperty();
    }

    ReadOnlyBooleanProperty cancellable() {
        return cancellable.getReadOnlyProperty();
    }

    <T> void submit(Supplier<T> command, Consumer<T> done) {
        submit(command, done, null);
    }

    <T> void submitCancellable(Function<BooleanSupplier, T> command, Consumer<T> done) {
        var cancelled = new AtomicBoolean();
        submit(() -> command.apply(cancelled::get), done, () -> cancelled.set(true));
    }

    private <T> void submit(Supplier<T> command, Consumer<T> done, Runnable cancel) {
        if (closed || busy.get()) {
            return;
        }

        Task<T> task = new Task<>() {
            @Override
            protected T call() {
                return command.get();
            }
        };
        task.setOnSucceeded(event -> {
            finish();
            if (!closed) {
                done.accept(task.getValue());
            }
        });
        task.setOnFailed(event -> {
            finish();
            if (!closed) {
                error.accept(task.getException());
            }
        });
        cancellation = cancel;
        busy.set(true);
        cancellable.set(cancel != null);
        worker.execute(task);
    }

    void cancel() {
        if (cancellation != null) {
            try {
                cancellation.run();
                cancellable.set(false);
            } catch (RuntimeException e) {
                error.accept(e);
            }
        }
    }

    private void finish() {
        cancellation = null;
        cancellable.set(false);
        busy.set(false);
    }

    @Override
    public void close() {
        closed = true;
        cancel();
        worker.shutdownNow();
    }
}
