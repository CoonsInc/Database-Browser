package org.databasebrowser.core.domain.sql;

public enum PlanNodeType {
    SCAN, INDEX_SCAN, SEARCH, JOIN, SORT, AGGREGATE, FILTER, OTHER, UNKNOWN
}
