package org.dbear.plugin.api.nosql.scylladb;

import java.util.List;
import java.util.Map;

public record ScyllaBatchGetRequest(
    List<Map<String, Object>> keys,
    List<String> projectionExpression
) {}
