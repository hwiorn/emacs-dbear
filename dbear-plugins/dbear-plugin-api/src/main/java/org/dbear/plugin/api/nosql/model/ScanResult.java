package org.dbear.plugin.api.nosql.model;

import java.util.List;

public record ScanResult(
    List<String> keys,
    String cursor,
    boolean hasMore
) {
    public static ScanResult of(List<String> keys, String cursor, boolean hasMore) {
        return new ScanResult(keys, cursor, hasMore);
    }
    
    public static ScanResult of(List<String> keys) {
        return new ScanResult(keys, "0", false);
    }
}
