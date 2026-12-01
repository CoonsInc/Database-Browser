package org.databasebrowser.core.domain;

/** Имя типа в диалекте адаптера. Пустое имя означает отсутствие объявления. */
@FunctionalInterface
public interface DataType {
    String name();
}
