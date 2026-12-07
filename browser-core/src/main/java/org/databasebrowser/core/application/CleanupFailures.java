package org.databasebrowser.core.application;

public final class CleanupFailures {
    private CleanupFailures() {}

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
