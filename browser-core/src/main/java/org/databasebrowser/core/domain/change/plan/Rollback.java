package org.databasebrowser.core.domain.change.plan;

public record Rollback(boolean transactional, boolean fullRollbackPossible, String limitations) {}
