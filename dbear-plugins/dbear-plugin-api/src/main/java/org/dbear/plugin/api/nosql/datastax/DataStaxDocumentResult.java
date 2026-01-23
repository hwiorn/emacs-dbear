package org.dbear.plugin.api.nosql.datastax;

import java.util.List;
import java.util.Map;

public record DataStaxDocumentResult(
    List<Map<String, Object>> documents,
    String pageState
) {}
