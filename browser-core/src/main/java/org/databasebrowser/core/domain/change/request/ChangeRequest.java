package org.databasebrowser.core.domain.change.request;

/** Черновик формы. Ошибки полей собираются до вызова адаптера. */
public sealed interface ChangeRequest permits CreateTable, DropTable, AddColumn, AlterColumn,
    DropColumn, AddConstraint, DropConstraint, CreateIndex, DropIndex, CreateView, AlterView,
    DropView {
    ChangeKind kind();
}
