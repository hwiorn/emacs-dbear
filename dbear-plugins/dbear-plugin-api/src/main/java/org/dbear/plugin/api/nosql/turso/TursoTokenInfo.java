package org.dbear.plugin.api.nosql.turso;

public record TursoTokenInfo(
    String jwt,
    String expiresAt
) {}
