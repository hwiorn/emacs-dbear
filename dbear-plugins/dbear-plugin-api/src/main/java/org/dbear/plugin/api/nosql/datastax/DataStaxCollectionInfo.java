package org.dbear.plugin.api.nosql.datastax;

public record DataStaxCollectionInfo(
    String name,
    boolean upgradeAvailable,
    String upgradeType
) {}
