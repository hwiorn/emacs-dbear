package org.dbear.plugin.api.nosql.scylladb;

public record ScyllaKeySchemaElement(
    String attributeName,
    String keyType
) {}
