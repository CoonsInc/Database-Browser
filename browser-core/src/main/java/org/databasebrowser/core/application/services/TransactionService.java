package org.databasebrowser.core.application.services;

import org.databasebrowser.core.domain.error.ConflictException;
import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.core.domain.sql.TransactionState;

public final class TransactionService {
    private final DatabaseSession session;

    public TransactionService(DatabaseSession session) {
        this.session = session;
    }

    public TransactionState state() {
        return session.transactionState();
    }

    public boolean isAutoCommit() {
        return state() == TransactionState.AUTO_COMMIT;
    }

    public boolean isInTransaction() {
        return state() == TransactionState.MANUAL_ACTIVE;
    }

    public void setAutoCommit(boolean enabled) {
        session.run(adapter -> {
            if (!enabled && adapter.readOnly()) {
                throw new UnsupportedFeatureException("Подключение открыто только для чтения");
            }
            adapter.transactions().setAutoCommit(enabled);
        });
    }

    private void requireActive() {
        if (!isInTransaction()) throw new ConflictException("Нет открытой транзакции");
    }

    public void commit() {
        session.run(adapter -> {
            requireActive();
            session.closeCursor();
            adapter.transactions().commit();
        });
    }

    public void rollback() {
        session.run(adapter -> {
            requireActive();
            session.closeCursor();
            adapter.transactions().rollback();
        });
    }
}
