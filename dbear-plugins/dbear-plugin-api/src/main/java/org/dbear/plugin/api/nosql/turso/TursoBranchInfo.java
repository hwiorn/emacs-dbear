package org.dbear.plugin.api.nosql.turso;

public record TursoBranchInfo(
    String name,
    String parentDatabase,
    String createdAt
) {}
