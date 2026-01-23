package org.dbear.plugin.api.nosql.scylladb;

import java.util.Map;

public record ScyllaBatchWriteRequest(
    String operation,
    Map<String, Object> item,
    Map<String, Object> key
) {}
