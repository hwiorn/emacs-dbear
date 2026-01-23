package org.dbear.plugin.api.nosql.turso;

import java.util.List;

public record TursoDatabaseInfo(
    String name,
    String dbId,
    String hostname,
    String group,
    String primaryRegion,
    List<String> regions,
    String type,
    String version,
    boolean sleeping,
    boolean blocked,
    String schema,
    boolean allowAttach,
    long sizeBytes
) {}
