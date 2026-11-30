package org.databasebrowser.core.domain.export;

@FunctionalInterface
public interface Cancellation {
    boolean requested();
}
