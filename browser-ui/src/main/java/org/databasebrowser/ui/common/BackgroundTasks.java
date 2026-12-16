package org.databasebrowser.ui.common;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.concurrent.Task;
import org.databasebrowser.core.domain.error.OperationCancelledException;

/** Последовательно выполняет обращения к ядру вне потока JavaFX. */
public final class BackgroundTasks implements AutoCloseable {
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

    public BackgroundTasks(Consumer<Throwable> error) {
        this.error = error;
    }

    public ReadOnlyBooleanProperty busy() {
        return busy.getReadOnlyProperty();
    }

    public ReadOnlyBooleanProperty cancellable() {
        return cancellable.getReadOnlyProperty();
    }

    public <T> void submit(Supplier<T> command, Consumer<T> done) {
        submit(command, done, error);
    }

    public <T> void submit(Supplier<T> command, Consumer<T> done, Consumer<Throwable> failed) {
        submit(command, done, failed, null);
    }

    /** Даёт текущей порции SQLite дочитаться до проверки флага отмены. */
    public <T> void submitCancellable(Function<BooleanSupplier, T> command, Consumer<T> done,
        Consumer<Throwable> failed) {
        var cancelled = new AtomicBoolean();
        submit(() -> command.apply(cancelled::get), done, failed, () -> cancelled.set(true));
    }

    public <T> void submitInterruptible(Supplier<T> command, Consumer<T> done) {
        submitInterruptible(command, done, error);
    }

    public <T> void submitInterruptible(Supplier<T> command, Consumer<T> done, Consumer<Throwable> failed) {
        var running = new AtomicReference<Thread>();
        var cancelled = new AtomicBoolean();
        submit(() -> {
            running.set(Thread.currentThread());
            try {
                if (cancelled.get()) {
                    throw new OperationCancelledException("Операция отменена");
                }
                return command.get();
            } finally {
                running.set(null);
            }
        }, done, failed, () -> {
            cancelled.set(true);
            var active = running.get();
            if (active != null) {
                active.interrupt();
            }
        });
    }

    private <T> void submit(Supplier<T> command, Consumer<T> done, Consumer<Throwable> failed, Runnable cancel) {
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
                failed.accept(task.getException());
            }
        });
        cancellation = cancel;
        busy.set(true);
        cancellable.set(cancel != null);
        worker.execute(task);
    }

    public void cancel() {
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
