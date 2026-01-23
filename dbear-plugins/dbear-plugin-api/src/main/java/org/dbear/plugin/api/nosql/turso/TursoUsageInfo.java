package org.dbear.plugin.api.nosql.turso;

public record TursoUsageInfo(
    String organization,
    String database,
    long rowsRead,
    long rowsWritten,
    long storageBytes,
    long bytesSynced,
    String periodStart,
    String periodEnd
) {}
