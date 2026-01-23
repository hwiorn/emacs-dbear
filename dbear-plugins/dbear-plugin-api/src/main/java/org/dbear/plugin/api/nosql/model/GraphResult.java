package org.dbear.plugin.api.nosql.model;

import java.util.List;
import java.util.Map;

public record GraphResult(
    List<Map<String, Object>> records,
    List<String> keys,
    long totalCount
) {
    public static GraphResult of(List<Map<String, Object>> records, List<String> keys, long totalCount) {
        return new GraphResult(records, keys, totalCount);
    }
    
    public static GraphResult of(List<Map<String, Object>> records, List<String> keys) {
        return new GraphResult(records, keys, records.size());
    }
}
