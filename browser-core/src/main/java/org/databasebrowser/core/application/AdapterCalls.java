package org.databasebrowser.core.application;

import java.util.function.Supplier;
import org.databasebrowser.core.domain.error.AdapterFailureException;
import org.databasebrowser.core.domain.error.CoreException;

public final class AdapterCalls {
    private AdapterCalls() {}

    public static <T> T call(Supplier<T> operation) {
        try {
            return operation.get();
        } catch (CoreException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new AdapterFailureException("Внутренняя ошибка адаптера");
        }
    }

    public static void run(Runnable operation) {
        call(() -> {
            operation.run();
            return null;
        });
    }

    public static RuntimeException combine(RuntimeException first, RuntimeException next) {
        if (first == null) {
            return next;
        }
        if (first != next) {
            first.addSuppressed(next);
        }
        return first;
    }
}
