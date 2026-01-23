package org.dbear.plugin.api.nosql.turso;

public record TursoReplicaInfo(
    String region,
    String hostname,
    String status,
    long lagBytes,
    long lagMs
) {}
