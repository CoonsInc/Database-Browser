package org.databasebrowser.core.domain.connection;

/** Сравнивает имена по правилам адаптера. */
@FunctionalInterface
public interface IdentifierRules {
    boolean equivalent(String left, String right);
}
