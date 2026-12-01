package org.databasebrowser.core.application.sql;

import java.util.concurrent.atomic.AtomicBoolean;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.ErrorCode;

final class SqlOperation {
    private AtomicBoolean active = new AtomicBoolean();
    private boolean started;

    synchronized AtomicBoolean start() {
        if (started) {
            throw new CoreException(ErrorCode.CONFLICT, "Идентификатор SQL-операции уже использован");
        }
        started = true;
        return active;
    }

    synchronized AtomicBoolean startFetch() {
        active = new AtomicBoolean();
        return active;
    }

    synchronized void finish(AtomicBoolean signal) {
        if (active == signal) {
            active = null;
        }
    }

    synchronized boolean cancel() {
        return active != null && !active.getAndSet(true);
    }
}
