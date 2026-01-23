package org.dbear.plugin.api.nosql;

public enum NoSqlCategory {
    DOCUMENT,
    KEY_VALUE,
    WIDE_COLUMN,
    GRAPH,
    VECTOR,
    TIME_SERIES,
    SEARCH,
    DISTRIBUTED_SQL  // For Turso, PlanetScale, etc. - SQL databases with platform APIs
}
