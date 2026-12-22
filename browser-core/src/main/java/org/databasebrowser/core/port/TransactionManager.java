package org.databasebrowser.core.port;

import org.databasebrowser.core.domain.error.UnsupportedFeatureException;
import org.databasebrowser.core.domain.sql.TransactionState;

public interface TransactionManager {
    TransactionManager AUTO_ONLY = new TransactionManager() {
        public TransactionState state() { return TransactionState.AUTO_COMMIT; }
        public void setAutoCommit(boolean enabled) { if (!enabled) throw unsupported(); }
        public void commit() { throw unsupported(); }
        public void rollback() { throw unsupported(); }

        private UnsupportedFeatureException unsupported() {
            return new UnsupportedFeatureException("Адаптер не поддерживает ручные транзакции");
        }
    };

    TransactionState state();
    void setAutoCommit(boolean enabled);
    void commit();
    void rollback();
}
