package org.dbear.plugin.api.nosql.scylladb;

import java.util.List;

public record ScyllaTableInfo(
    String tableName,
    String tableStatus,
    List<ScyllaAttributeDefinition> attributeDefinitions,
    List<ScyllaKeySchemaElement> keySchema,
    long itemCount,
    long tableSizeBytes,
    String creationDateTime
) {}
