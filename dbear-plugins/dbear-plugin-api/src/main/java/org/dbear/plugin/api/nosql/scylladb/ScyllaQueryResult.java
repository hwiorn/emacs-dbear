package org.dbear.plugin.api.nosql.scylladb;

import java.util.List;
import java.util.Map;

public record ScyllaQueryResult(
    List<Map<String, Object>> items,
    int count,
    int scannedCount,
    String lastEvaluatedKey
) {}
