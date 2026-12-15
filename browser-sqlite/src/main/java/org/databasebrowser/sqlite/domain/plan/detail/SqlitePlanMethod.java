package org.databasebrowser.sqlite.domain.plan.detail;

import org.databasebrowser.core.domain.plan.detail.PlanMethod;

public enum SqlitePlanMethod implements PlanMethod {
    TEMPORARY_BTREE;

    @Override
    public String displayName() {
        return "временное B-дерево";
    }
}
